-- Answering the agent's edits that wait for you, in the file's buffer.
--
-- With approvals on `ask` the agent's edit isn't written until you allow it: the buffer shows
-- what it proposes (the lines it would replace marked, the new ones as virtual lines), nothing
-- on disk changes. On `review` and `edits` the edit is written and you are asked to keep it or
-- put it back: the buffer shows it as the changes to review (neo.review).
--
-- :NeoAllow lets it go ahead (keeps what was written), :NeoDeny turns it down (puts it back).
-- It is the same answer as the Keep and Revert buttons of the card in term, which then shows
-- who answered; an answer given there takes the proposal out of the buffer too.
-- The helper (apps/nvim/src/approvals.rs) tells which questions wait and sends the answers.

local A = {}

local ns = vim.api.nvim_create_namespace("neo-approvals")
local group = vim.api.nvim_create_augroup("neo-approvals", { clear = true })

vim.api.nvim_set_hl(0, "NeoAdded", { default = true, link = "DiffAdd" })
vim.api.nvim_set_hl(0, "NeoRemoved", { default = true, link = "DiffDelete" })
vim.api.nvim_set_hl(0, "NeoNote", { default = true, link = "DiagnosticVirtualTextInfo" })

--- id → { id, session, agent, title, written, always, edits = { { path, old, new } } }
local waiting = {}
--- The ids in the order they started to wait.
local order = {}
--- path → when it was allowed (vim.uv.now()): the write that follows needn't be reviewed again.
local approved = {}
local APPROVED_FOR_MS = 15000

local function normalize(path)
  return vim.fs.normalize(path)
end

--- The lines of a text as a buffer holds them: no BOM, no CRLF, no last empty line.
local function split(text)
  text = (text or ""):gsub("^\239\187\191", "")
  text = text:gsub("\r\n", "\n")
  local lines = vim.split(text, "\n", { plain = true })
  if lines[#lines] == "" then
    table.remove(lines)
  end
  return lines
end

--- The loaded buffer of `path`, if any.
local function buffer_of(path)
  local buf = vim.fn.bufnr(normalize(path))
  if buf > 0 and vim.api.nvim_buf_is_loaded(buf) then
    return buf
  end
end

--- Where `block` sits in `lines` (its first line), or nil.
local function find(lines, block)
  if #block == 0 then
    return nil
  end
  for i = 1, #lines - #block + 1 do
    if lines[i] == block[1] then
      local same = true
      for j = 2, #block do
        if lines[i + j - 1] ~= block[j] then
          same = false
          break
        end
      end
      if same then
        return i
      end
    end
  end
end

--- Where an edit sits in a buffer holding `lines`: { start, old, new }, the buffer's lines from
--- `start` being what the edit replaces (waiting) or wrote (written). The diff of an edit may be
--- only the snippet it changes, and the whole file is the snippet then. nil when the buffer
--- doesn't hold it (it changed since).
local function region(edit, lines, written)
  local old, new = split(edit.old), split(edit.new)
  if edit.old == nil and not written then
    -- A new file, or one it overwrites: all of the buffer goes.
    local all = (#lines == 1 and lines[1] == "") and {} or lines
    return { start = 1, old = all, new = new }
  end
  local at = find(lines, written and new or old)
  if at then
    return { start = at, old = old, new = new }
  end
end

--- The hunks between what the region held and holds: { old_start, old_count, new_start, new_count }.
local function hunks(r)
  local function text(lines)
    return #lines == 0 and "" or (table.concat(lines, "\n") .. "\n")
  end
  return vim.diff(text(r.old), text(r.new), { result_type = "indices", algorithm = "histogram" }) or {}
end

local function expand(buf, text)
  return (text:gsub("\t", string.rep(" ", vim.bo[buf].tabstop)))
end

--- Shows what the agent proposes: the lines it replaces marked, its new lines under them.
local function draw_proposal(buf, r)
  local count = vim.api.nvim_buf_line_count(buf)
  local first = true
  for _, h in ipairs(hunks(r)) do
    local old_start, old_count, new_start, new_count = h[1], h[2], h[3], h[4]
    for i = old_start, old_start + old_count - 1 do
      vim.api.nvim_buf_set_extmark(buf, ns, r.start + i - 2, 0, { line_hl_group = "NeoRemoved", priority = 120 })
    end
    local virt = {}
    for i = new_start, new_start + new_count - 1 do
      table.insert(virt, { { expand(buf, r.new[i] or ""), "NeoAdded" } })
    end
    -- After the last line it replaces, or after the line before an insertion.
    local row = r.start + old_start + math.max(old_count, 1) - 3
    local above = old_count == 0 and old_start == 0
    if above then
      row = r.start - 1
    end
    row = math.min(math.max(row, 0), count - 1)
    if #virt > 0 then
      vim.api.nvim_buf_set_extmark(buf, ns, row, 0, { virt_lines = virt, virt_lines_above = above })
    end
    if first then
      first = false
      local mark = math.min(math.max(r.start + math.max(old_start, 1) - 2, 0), count - 1)
      vim.api.nvim_buf_set_extmark(buf, ns, mark, 0, {
        virt_text = { { "  ◀ the agent proposes this: :NeoAllow or :NeoDeny", "NeoNote" } },
      })
    end
  end
end

--- A written edit is a change to review: the buffer's base is what the file was before it.
--- Done once for each question and buffer, so what you kept or reverted isn't asked again.
local function adopt(buf, r, q)
  local review = require("neo.review")
  q.adopted = q.adopted or {}
  if q.adopted[buf] or not require("neo").config.review or review.pending(buf) then
    return
  end
  q.adopted[buf] = true
  local lines = vim.api.nvim_buf_get_lines(buf, 0, -1, false)
  local base = vim.list_slice(lines, 1, r.start - 1)
  vim.list_extend(base, r.old)
  vim.list_extend(base, vim.list_slice(lines, r.start + #r.new, #lines))
  review.changed(buf, base, q.session)
end

--- Shows what waits for the file of `buf`.
function A.draw(buf)
  if not vim.api.nvim_buf_is_valid(buf) then
    return
  end
  vim.api.nvim_buf_clear_namespace(buf, ns, 0, -1)
  local name = normalize(vim.api.nvim_buf_get_name(buf))
  local lines
  for _, id in ipairs(order) do
    local q = waiting[id]
    for _, edit in ipairs(q.edits) do
      if normalize(edit.path) == name then
        lines = lines or vim.api.nvim_buf_get_lines(buf, 0, -1, false)
        local r = region(edit, lines, q.written)
        if r and q.written then
          adopt(buf, r, q)
        elseif r then
          draw_proposal(buf, r)
        end
      end
    end
  end
end

local function draw_all()
  for _, buf in ipairs(vim.api.nvim_list_bufs()) do
    if vim.api.nvim_buf_is_loaded(buf) then
      A.draw(buf)
    end
  end
end

--- How many questions wait for you.
function A.count()
  return #order
end

local function listen()
  if #vim.api.nvim_get_autocmds({ group = group }) > 0 then
    return
  end
  -- A file opened or changed while a question waits shows it too.
  vim.api.nvim_create_autocmd({ "BufReadPost", "BufWinEnter", "TextChanged", "TextChangedI" }, {
    group = group,
    callback = function(a)
      if #order > 0 then
        A.draw(a.buf)
      end
    end,
  })
end

--- Whether `path` was just allowed, here or in term: the write that follows is no change to
--- review again. Asking takes the allowance, a second report of the same write shows nothing
--- anyway.
function A.approved(path)
  local at = approved[normalize(path)]
  approved[normalize(path)] = nil
  return at ~= nil and vim.uv.now() - at < APPROVED_FOR_MS
end

local function remove(id)
  waiting[id] = nil
  for i, other in ipairs(order) do
    if other == id then
      table.remove(order, i)
      break
    end
  end
end

--- A message from the helper: a question starts to wait, or was answered.
function A.handle(msg)
  if msg.type == "approval" then
    listen()
    if not waiting[msg.id] then
      table.insert(order, msg.id)
    end
    waiting[msg.id] = msg
    draw_all()
    vim.notify(
      ("neo: waiting for you: %s (:NeoWaiting to look, :NeoAllow or :NeoDeny)"):format(msg.title),
      vim.log.levels.WARN
    )
  elseif msg.type == "approval_done" then
    local q = waiting[msg.id]
    if not q then
      return
    end
    remove(msg.id)
    for _, edit in ipairs(q.edits) do
      local buf = buffer_of(edit.path)
      if msg.allowed and q.written and buf then
        -- Kept: the changes to review in it are reviewed.
        vim.api.nvim_buf_call(buf, function()
          require("neo.review").keep_all()
        end)
      elseif msg.allowed then
        approved[normalize(edit.path)] = vim.uv.now()
      end
    end
    draw_all()
  end
end

--- The question to answer: the one about the file in front of you, else the first to wait.
local function pick()
  local name = normalize(vim.api.nvim_buf_get_name(0))
  for _, id in ipairs(order) do
    for _, edit in ipairs(waiting[id].edits) do
      if normalize(edit.path) == name then
        return waiting[id]
      end
    end
  end
  return waiting[order[1]]
end

local function answer(allow, always)
  local q = pick()
  if not q then
    return vim.notify("neo: nothing waits for you", vim.log.levels.INFO)
  end
  require("neo").write({ type = "answer", id = q.id, allow = allow, always = always and q.always or false })
end

--- Lets the agent's edit go ahead (written already: keeps it). `always`: for the session.
function A.allow(always)
  answer(true, always)
end

--- Turns the agent's edit down (written already: puts the file back).
function A.deny()
  answer(false, false)
end

--- Where each question waits: { path, line } of every hunk, in the order they came.
local function places()
  local out = {}
  for _, id in ipairs(order) do
    local q = waiting[id]
    for _, edit in ipairs(q.edits) do
      local buf = buffer_of(edit.path)
      local lines = buf and vim.api.nvim_buf_get_lines(buf, 0, -1, false)
        or (vim.fn.filereadable(edit.path) == 1 and vim.fn.readfile(edit.path) or {})
      local r = region(edit, lines, q.written)
      local at = {}
      for _, h in ipairs(r and hunks(r) or {}) do
        local line = q.written and h[3] or h[1]
        table.insert(at, r.start + math.max(line, 1) - 1)
      end
      if #at == 0 then
        at = { 1 }
      end
      for _, line in ipairs(at) do
        table.insert(out, { path = normalize(edit.path), line = line })
      end
    end
  end
  return out
end

--- Goes to the next place a question waits: its file at the first changed line, and on from
--- there to the next change and the next question.
function A.jump()
  local all = places()
  if #all == 0 then
    return vim.notify("neo: nothing waits for you", vim.log.levels.INFO)
  end
  local name = normalize(vim.api.nvim_buf_get_name(0))
  local line = vim.api.nvim_win_get_cursor(0)[1]
  local here = 0
  for i, p in ipairs(all) do
    if p.path == name and p.line <= line then
      here = i
    end
  end
  local target = all[here % #all + 1]
  local win = vim.api.nvim_get_current_win()
  if vim.bo.buftype ~= "" or vim.api.nvim_win_get_config(win).relative ~= "" then
    for _, w in ipairs(vim.api.nvim_tabpage_list_wins(0)) do
      if vim.bo[vim.api.nvim_win_get_buf(w)].buftype == "" and vim.api.nvim_win_get_config(w).relative == "" then
        win = w
        break
      end
    end
    vim.api.nvim_set_current_win(win)
  end
  if name ~= target.path then
    vim.cmd("edit " .. vim.fn.fnameescape(target.path))
  end
  vim.cmd("normal! m'")
  vim.api.nvim_win_set_cursor(0, { math.min(target.line, vim.api.nvim_buf_line_count(0)), 0 })
  vim.cmd("normal! zz")
  A.draw(vim.api.nvim_get_current_buf())
end

return A

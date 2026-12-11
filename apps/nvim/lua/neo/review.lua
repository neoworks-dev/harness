-- Reviewing the agent's edits where you work: a file the agent changes shows what changed as
-- hunks in the buffer (its lines highlighted, the lines it replaced above them), until you keep
-- or revert each. A revert puts the lines back, writes the file and tells the agent at its next
-- turn (app.note).
--
-- Per buffer it keeps the lines from before the agent's first edit not yet reviewed (the base);
-- the hunks are the difference between that and the buffer now, worked out again whenever
-- either changes. Keeping a hunk moves it into the base; reverting one puts its base lines into
-- the buffer.

local R = {}

local ns = vim.api.nvim_create_namespace("neo-review")
-- buffer → { base = { lines }, session = id }
local reviews = {}

vim.api.nvim_set_hl(0, "NeoAdded", { default = true, link = "DiffAdd" })
vim.api.nvim_set_hl(0, "NeoRemoved", { default = true, link = "DiffDelete" })

local function lines(buf)
  return vim.api.nvim_buf_get_lines(buf, 0, -1, false)
end

--- The hunks of `buf`: { old_start, old_count, new_start, new_count } as vim.diff gives them (a
--- count of 0 has its start on the line before).
local function hunks(buf)
  local r = reviews[buf]
  if not r then
    return {}
  end
  local a = table.concat(r.base, "\n") .. "\n"
  local b = table.concat(lines(buf), "\n") .. "\n"
  return vim.diff(a, b, { result_type = "indices", algorithm = "histogram" }) or {}
end

--- The lines a hunk takes in the buffer now, first and last (a deletion: the line it follows).
local function span(h)
  local first = math.max(h[3], 1)
  return first, math.max(h[3] + h[4] - 1, first)
end

function R.draw(buf)
  require("neo.status").redraw()
  if not vim.api.nvim_buf_is_valid(buf) then
    reviews[buf] = nil
    return
  end
  vim.api.nvim_buf_clear_namespace(buf, ns, 0, -1)
  local r = reviews[buf]
  if not r then
    return
  end
  local hs = hunks(buf)
  if #hs == 0 then
    reviews[buf] = nil
    return
  end
  for _, h in ipairs(hs) do
    local old_start, old_count, new_start, new_count = h[1], h[2], h[3], h[4]
    for i = 0, new_count - 1 do
      vim.api.nvim_buf_set_extmark(buf, ns, new_start - 1 + i, 0, { line_hl_group = "NeoAdded", priority = 120 })
    end
    if old_count > 0 then
      local virt = {}
      for i = old_start, old_start + old_count - 1 do
        table.insert(virt, { { r.base[i] or "", "NeoRemoved" } })
      end
      local count = vim.api.nvim_buf_line_count(buf)
      if new_count > 0 then
        vim.api.nvim_buf_set_extmark(buf, ns, new_start - 1, 0, { virt_lines = virt, virt_lines_above = true })
      elseif new_start == 0 then
        vim.api.nvim_buf_set_extmark(buf, ns, 0, 0, { virt_lines = virt, virt_lines_above = true })
      else
        vim.api.nvim_buf_set_extmark(buf, ns, math.min(new_start, count) - 1, 0, { virt_lines = virt })
      end
    end
  end
end

--- The agent changed `buf`'s file and it is reloaded: `before` is what the buffer held.
function R.changed(buf, before, session)
  local r = reviews[buf]
  if not r then
    r = { base = before }
    reviews[buf] = r
    vim.api.nvim_create_autocmd({ "TextChanged", "TextChangedI" }, {
      group = vim.api.nvim_create_augroup("neo-review-" .. buf, { clear = true }),
      buffer = buf,
      callback = function()
        R.draw(buf)
      end,
    })
  end
  r.session = session or r.session
  R.draw(buf)
end

--- The hunk under the cursor in the current buffer, or nil.
local function here()
  local buf = vim.api.nvim_get_current_buf()
  local line = vim.api.nvim_win_get_cursor(0)[1]
  for _, h in ipairs(hunks(buf)) do
    local first, last = span(h)
    if line >= first and line <= last then
      return buf, h
    end
  end
  return buf, nil
end

local function keep_hunk(buf, h)
  local r = reviews[buf]
  local now = vim.api.nvim_buf_get_lines(buf, h[3] > 0 and h[3] - 1 or 0, h[3] - 1 + h[4], false)
  if h[4] == 0 then
    now = {}
  end
  local at = h[2] == 0 and h[1] + 1 or h[1]
  for _ = 1, h[2] do
    table.remove(r.base, at)
  end
  for i = #now, 1, -1 do
    table.insert(r.base, at, now[i])
  end
end

local function revert_hunk(buf, h)
  local r = reviews[buf]
  local old = {}
  for i = h[1], h[1] + h[2] - 1 do
    table.insert(old, r.base[i])
  end
  if h[4] == 0 then
    vim.api.nvim_buf_set_lines(buf, h[3], h[3], false, old)
  else
    vim.api.nvim_buf_set_lines(buf, h[3] - 1, h[3] - 1 + h[4], false, old)
  end
end

local function tell(buf, what)
  local r = reviews[buf]
  local path = vim.fn.fnamemodify(vim.api.nvim_buf_get_name(buf), ":.")
  require("neo").write({
    type = "note",
    session = r and r.session,
    text = ("In nvim the user reverted your change to %s (%s): those lines are as before your edit."):format(
      path,
      what
    ),
  })
end

local function save(buf)
  vim.api.nvim_buf_call(buf, function()
    vim.cmd("silent write")
  end)
end

function R.keep()
  local buf, h = here()
  if not h then
    return vim.notify("neo: no change of the agent's here", vim.log.levels.INFO)
  end
  keep_hunk(buf, h)
  R.draw(buf)
end

function R.revert()
  local buf, h = here()
  if not h then
    return vim.notify("neo: no change of the agent's here", vim.log.levels.INFO)
  end
  local first, last = span(h)
  revert_hunk(buf, h)
  save(buf)
  tell(buf, first == last and ("line " .. first) or ("lines " .. first .. "-" .. last))
  R.draw(buf)
end

function R.keep_all()
  local buf = vim.api.nvim_get_current_buf()
  reviews[buf] = nil
  R.draw(buf)
end

function R.revert_all()
  local buf = vim.api.nvim_get_current_buf()
  local r = reviews[buf]
  if not r then
    return
  end
  vim.api.nvim_buf_set_lines(buf, 0, -1, false, r.base)
  save(buf)
  tell(buf, "all of it")
  reviews[buf] = nil
  R.draw(buf)
end

--- Moves to the next (`dir` 1) or previous (-1) change of the agent's in the buffer.
function R.jump(dir)
  local line = vim.api.nvim_win_get_cursor(0)[1]
  local starts = {}
  for _, h in ipairs(hunks(vim.api.nvim_get_current_buf())) do
    table.insert(starts, (span(h)))
  end
  local target
  for i = dir > 0 and 1 or #starts, dir > 0 and #starts or 1, dir do
    if (dir > 0 and starts[i] > line) or (dir < 0 and starts[i] < line) then
      target = starts[i]
      break
    end
  end
  if target then
    vim.cmd("normal! m'")
    vim.api.nvim_win_set_cursor(0, { target, 0 })
  end
end

--- Every change of the agent's still to review, in the quickfix list.
function R.list()
  local items = {}
  for buf in pairs(reviews) do
    if vim.api.nvim_buf_is_valid(buf) then
      for _, h in ipairs(hunks(buf)) do
        local first, last = span(h)
        table.insert(items, {
          bufnr = buf,
          lnum = first,
          text = ("agent: +%d −%d (lines %d-%d)"):format(h[4], h[2], first, last),
        })
      end
    end
  end
  vim.fn.setqflist({}, " ", { title = "neo: changes to review", items = items })
  if #items > 0 then
    vim.cmd("botright copen")
  else
    vim.notify("neo: nothing to review", vim.log.levels.INFO)
  end
  return #items
end

--- How many changes of the agent's are left to review, in all buffers.
function R.count()
  local n = 0
  for buf in pairs(reviews) do
    if vim.api.nvim_buf_is_valid(buf) then
      n = n + #hunks(buf)
    end
  end
  return n
end

--- Whether `buf` has changes of the agent's to review.
function R.pending(buf)
  return #hunks(buf) > 0
end

return R

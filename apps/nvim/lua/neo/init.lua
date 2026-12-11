-- neo in Neovim: send code to the agent's prompt in term, and let the agent show you code here.
--
-- Starts `neo-nvim` as a job and talks JSON lines with it (see apps/nvim/src/main.rs). The job
-- registers nvim with the daemon as an app with tools (show, locations, view), runs them here,
-- and reloads the files the agent changes.

local M = {}

--- The helper: built in this repo (`task build` puts it in bin/, cargo in target/), else
--- `neo-nvim` on the PATH.
local function built(name)
  local here = debug.getinfo(1, "S").source:sub(2) -- <repo>/apps/nvim/lua/neo/init.lua
  local repo = vim.fs.dirname(vim.fs.dirname(vim.fs.dirname(vim.fs.dirname(vim.fs.dirname(here)))))
  for _, bin in ipairs({ "/bin/", "/target/release/", "/target/debug/" }) do
    if vim.fn.executable(repo .. bin .. name) == 1 then
      return repo .. bin .. name
    end
  end
  return name
end

M.config = {
  -- The helper, and its arguments before `--cwd <dir>`.
  cmd = { built("neo-nvim") },
  -- The chat beside the code (neo.chat): what runs in it, its share of the width, and the key
  -- that goes back to the code from inside it (map the same key to :NeoChat everywhere else).
  -- Alt-a reaches nvim through tmux and every terminal; Ctrl-. needs the kitty keyboard protocol.
  chat = { cmd = { built("neo") }, width = 0.4, key = "<M-a>" },
  -- Start when nvim starts, so the agent can show you code without a `:Neo` first.
  autostart = true,
  -- Show the agent's edits as changes to keep or revert (see neo.review).
  review = true,
  -- `:Neo` on lines with diagnostics sends them too.
  diagnostics = true,
}

local ns = vim.api.nvim_create_namespace("neo")
local group = vim.api.nvim_create_augroup("neo", { clear = true })
local job = nil
-- The name the daemon knows this nvim by (`nvim`, `nvim-2`…), once registered.
M.app = nil
-- The window code is in: the current one, unless that is a terminal (term itself, say) or a list.
local code_win = nil

vim.api.nvim_set_hl(0, "NeoShown", { default = true, link = "Visual" })
vim.api.nvim_set_hl(0, "NeoNote", { default = true, link = "DiagnosticVirtualTextInfo" })

local function write(msg)
  if job then
    vim.fn.chansend(job, vim.json.encode(msg) .. "\n")
  end
end
--- A message to the helper (see apps/nvim/src/main.rs), for neo.review and neo.follow.
M.write = write

local function is_code(win)
  return win
    and vim.api.nvim_win_is_valid(win)
    and vim.bo[vim.api.nvim_win_get_buf(win)].buftype == ""
    and vim.api.nvim_win_get_config(win).relative == ""
end

--- The window to show code in: the current one if it holds a file, else the last one that did,
--- else any in the tab; nil when there is none.
local function target_win()
  local cur = vim.api.nvim_get_current_win()
  if is_code(cur) then
    return cur
  end
  if is_code(code_win) then
    return code_win
  end
  for _, w in ipairs(vim.api.nvim_tabpage_list_wins(0)) do
    if is_code(w) then
      return w
    end
  end
end
M.code_window = target_win

local function resolve(path)
  if path:sub(1, 1) ~= "/" and path:sub(1, 1) ~= "~" then
    path = vim.fn.getcwd() .. "/" .. path
  end
  return vim.fs.normalize(path)
end

--- The loaded buffer of `path`, if any.
local function buffer_of(path)
  local buf = vim.fn.bufnr(resolve(path))
  if buf > 0 and vim.api.nvim_buf_is_loaded(buf) then
    return buf
  end
end

-- ---- what the agent can do here ----

local methods = {}

--- Shows a file at a line in the code window, the lines highlighted and the note beside them.
--- The code window keeps its buffer's unsaved changes: that buffer is hidden, not abandoned.
function methods.show(p)
  local path = resolve(p.path)
  if vim.fn.filereadable(path) == 0 then
    error("no such file: " .. path)
  end
  local win = target_win()
  if not win then
    win = vim.api.nvim_open_win(0, false, { split = "above", win = 0 })
  end
  local buf = vim.fn.bufadd(path)
  vim.fn.bufload(buf)
  vim.bo[buf].buflisted = true
  local old = vim.api.nvim_win_get_buf(win)
  if old ~= buf then
    -- Unsaved changes stay in the buffer left behind; Ctrl-O goes back to it.
    vim.bo[old].bufhidden = vim.bo[old].modified and "hide" or vim.bo[old].bufhidden
    vim.api.nvim_win_call(win, function()
      vim.cmd("normal! m'")
    end)
    vim.api.nvim_win_set_buf(win, buf)
  end
  local last = vim.api.nvim_buf_line_count(buf)
  local from = math.min(math.max(p.line, 1), last)
  local to = math.min(math.max(p.end_line or from, from), last)
  vim.api.nvim_win_set_cursor(win, { from, 0 })
  vim.api.nvim_win_call(win, function()
    vim.cmd(to - from + 1 > vim.api.nvim_win_get_height(win) / 2 and "normal! zt" or "normal! zz")
  end)
  for _, b in ipairs(vim.api.nvim_list_bufs()) do
    vim.api.nvim_buf_clear_namespace(b, ns, 0, -1)
  end
  for l = from, to do
    vim.api.nvim_buf_set_extmark(buf, ns, l - 1, 0, { line_hl_group = "NeoShown" })
  end
  if p.note and p.note ~= "" then
    vim.api.nvim_buf_set_extmark(buf, ns, from - 1, 0, {
      virt_lines = { { { "▎ " .. p.note, "NeoNote" } } },
      virt_lines_above = true,
    })
  end
  -- The highlight goes once the user starts changing the file.
  vim.api.nvim_create_autocmd({ "InsertEnter", "TextChanged" }, {
    group = group,
    buffer = buf,
    once = true,
    callback = function()
      vim.api.nvim_buf_clear_namespace(buf, ns, 0, -1)
    end,
  })
  return { path = path, line = from, end_line = to }
end

--- Fills the quickfix list and opens it, the code window keeping the focus.
function methods.locations(p)
  local items = {}
  for _, it in ipairs(p.items or {}) do
    table.insert(items, { filename = resolve(it.path), lnum = it.line, text = it.text or "" })
  end
  vim.fn.setqflist({}, " ", { title = p.title or "neo", items = items })
  local cur = vim.api.nvim_get_current_win()
  vim.cmd("botright copen")
  if vim.api.nvim_win_is_valid(cur) then
    vim.api.nvim_set_current_win(cur)
  end
  return { count = #items }
end

--- What the user looks at: the code window's file, cursor, lines in sight, selection.
function methods.view()
  local win = target_win()
  if not win then
    return { file = nil }
  end
  local buf = vim.api.nvim_win_get_buf(win)
  local cursor = vim.api.nvim_win_get_cursor(win)
  local out = {
    file = vim.api.nvim_buf_get_name(buf),
    filetype = vim.bo[buf].filetype,
    line = cursor[1],
    col = cursor[2] + 1,
    unsaved = vim.bo[buf].modified,
    visible = vim.api.nvim_win_call(win, function()
      return { top = vim.fn.line("w0"), bottom = vim.fn.line("w$") }
    end),
  }
  -- The selection being made, else the last one in this buffer.
  local mode = vim.api.nvim_get_mode().mode
  local from, to
  if win == vim.api.nvim_get_current_win() and mode:match("^[vV\22]") then
    from, to = vim.fn.line("v"), vim.fn.line(".")
  else
    local a, b = vim.api.nvim_buf_get_mark(buf, "<"), vim.api.nvim_buf_get_mark(buf, ">")
    if a[1] > 0 then
      from, to = a[1], b[1]
    end
  end
  if from then
    from, to = math.min(from, to), math.max(from, to)
    out.selection = {
      start = from,
      ["end"] = to,
      text = table.concat(vim.api.nvim_buf_get_lines(buf, from - 1, to, false), "\n"),
    }
  end
  return out
end

--- Sets the agent's findings on a file as diagnostics (see neo.diagnostics).
function methods.diagnostics(p)
  return require("neo.diagnostics").set(p, resolve(p.path))
end

--- Takes the agent's diagnostics off a file, or off all.
function methods.clear_diagnostics(p)
  return require("neo.diagnostics").clear(p.path and resolve(p.path))
end

-- ---- the job ----

--- The agent (or another app) changed `path`: reload its buffer, and review what the agent wrote.
local function changed(path, session)
  local buf = buffer_of(path)
  if not buf then
    return
  end
  if vim.bo[buf].modified then
    vim.notify(
      ("neo: the agent changed %s, and you have unsaved changes in it"):format(vim.fn.fnamemodify(path, ":.")),
      vim.log.levels.WARN
    )
    return
  end
  -- Reload, the windows on it keeping their place, without the W11 question `autoread` off asks.
  local before = vim.api.nvim_buf_get_lines(buf, 0, -1, false)
  local autoread = vim.bo[buf].autoread
  vim.bo[buf].autoread = true
  vim.cmd("checktime " .. buf)
  vim.bo[buf].autoread = autoread
  -- An edit you allowed (here or in term) isn't one to review again.
  if M.config.review and not require("neo.approvals").approved(path) then
    require("neo.review").changed(buf, before, session)
  end
end

local last_context = nil

local function send_context()
  local win = target_win()
  if not win or not M.app then
    return
  end
  local buf = vim.api.nvim_win_get_buf(win)
  local ctx = { type = "context", file = vim.api.nvim_buf_get_name(buf), line = vim.api.nvim_win_get_cursor(win)[1] }
  local key = ctx.file .. ":" .. ctx.line
  if key ~= last_context then
    last_context = key
    write(ctx)
  end
end

local function handle(line)
  local ok, msg = pcall(vim.json.decode, line, { luanil = { object = true, array = true } })
  if not ok or type(msg) ~= "table" then
    return
  end
  if msg.type == "ready" then
    M.app = msg.app
    require("neo.status").set(nil)
    send_context()
  elseif msg.type == "status" then
    require("neo.status").set(msg)
  elseif msg.type == "sessions" then
    require("neo.sessions").show(msg)
  elseif msg.type == "notify" then
    vim.notify(msg.text, vim.log.levels[(msg.level or "info"):upper()] or vim.log.levels.INFO)
  elseif msg.type == "changed" then
    changed(msg.path, msg.session)
  elseif msg.type == "follow" then
    require("neo.follow").show(msg.path, msg.line)
  elseif msg.type == "approval" or msg.type == "approval_done" then
    require("neo.approvals").handle(msg)
  elseif vim.startswith(msg.type or "", "ask_") then
    require("neo.ask").handle(msg)
  elseif msg.type == "follow_stopped" then
    require("neo.follow").on = false
  elseif msg.type == "call" then
    local f = methods[msg.method]
    local done, result = false, "no method " .. tostring(msg.method)
    if f then
      done, result = pcall(f, msg.params or {})
    end
    if done then
      write({ type = "reply", id = msg.id, result = result })
    else
      write({ type = "reply", id = msg.id, error = tostring(result) })
    end
  end
end

function M.start()
  if job then
    return
  end
  local cmd = vim.list_extend(vim.deepcopy(M.config.cmd), { "--cwd", vim.fn.getcwd() })
  local partial = ""
  local id = vim.fn.jobstart(cmd, {
    on_stdout = function(_, data)
      data[1] = partial .. data[1]
      partial = table.remove(data)
      for _, l in ipairs(data) do
        if l ~= "" then
          handle(l)
        end
      end
    end,
    on_exit = function()
      job, M.app, last_context = nil, nil, nil
    end,
  })
  if id <= 0 then
    vim.notify("neo: can't run " .. M.config.cmd[1], vim.log.levels.ERROR)
    return
  end
  job = id
end

function M.stop()
  if job then
    vim.fn.jobstop(job)
  end
end

--- For a statusline: what the session nvim works with is doing and the agent's changes left to
--- review here, e.g. `neo: running, 2 to review`. Empty when nvim isn't connected to neo.
function M.statusline()
  return require("neo.status").line()
end

local severities = { "error", "warning", "info", "hint" }

--- The diagnostics on lines `from`..`to` of `buf`: `12: error TS2345: Argument of…`, one a line.
local function diagnostics(buf, from, to)
  local out = {}
  local all = vim.diagnostic.get(buf)
  table.sort(all, function(a, b)
    return a.lnum < b.lnum or (a.lnum == b.lnum and a.severity < b.severity)
  end)
  for _, d in ipairs(all) do
    if d.lnum + 1 >= from and d.lnum + 1 <= to then
      local code = d.code and (" " .. (d.source or "") .. tostring(d.code)) or ""
      local message = d.message:gsub("\n.*", "")
      table.insert(out, ("%d: %s%s: %s"):format(d.lnum + 1, severities[d.severity] or "note", code, message))
    end
  end
  return out
end

--- `@path:12-30` for lines `from`..`to` of the current buffer, with the lines themselves when the
--- file on disk isn't what the buffer shows and the diagnostics on them; then `text`, if any.
function M.mention(from, to, text)
  local buf = vim.api.nvim_get_current_buf()
  local name = vim.api.nvim_buf_get_name(buf)
  local path = name ~= "" and vim.fn.fnamemodify(name, ":.") or "[No Name]"
  local out = "@" .. path .. ":" .. (from == to and from or (from .. "-" .. to))
  if text and text ~= "" then
    out = out .. " " .. text
  end
  if name == "" or vim.bo[buf].modified then
    local lines = vim.api.nvim_buf_get_lines(buf, from - 1, to, false)
    out = out .. "\n(unsaved)\n```" .. vim.bo[buf].filetype .. "\n" .. table.concat(lines, "\n") .. "\n```"
  end
  local found = M.config.diagnostics and diagnostics(buf, from, to) or {}
  if #found > 0 then
    out = out .. "\n" .. table.concat(found, "\n")
  end
  return out
end

--- Puts lines `from`..`to` of the current buffer into term's prompt, for you to ask about them.
function M.send(from, to, text)
  M.start()
  if not job then
    return
  end
  -- The file says which session it goes to: the one working in its folder.
  write({ type = "send", text = M.mention(from, to, text), file = vim.api.nvim_buf_get_name(0) })
  -- The chat beside the code takes you to its prompt, to ask about them.
  require("neo.chat").focus_if_running()
end

function M.setup(opts)
  M.config = vim.tbl_deep_extend("force", M.config, opts or {})
  vim.api.nvim_create_autocmd({ "WinEnter", "BufEnter" }, {
    group = group,
    callback = function()
      local w = vim.api.nvim_get_current_win()
      if is_code(w) then
        code_win = w
      end
    end,
  })
  vim.api.nvim_create_autocmd({ "BufEnter", "CursorHold" }, { group = group, callback = send_context })
  vim.api.nvim_create_autocmd("BufWritePost", {
    group = group,
    callback = function(a)
      write({ type = "saved", path = vim.api.nvim_buf_get_name(a.buf) })
    end,
  })
  vim.api.nvim_create_autocmd("VimLeavePre", { group = group, callback = M.stop })
  if M.config.autostart then
    if vim.v.vim_did_enter == 1 then
      M.start()
    else
      vim.api.nvim_create_autocmd("VimEnter", { group = group, once = true, callback = M.start })
    end
  end
end

function M.clear()
  for _, b in ipairs(vim.api.nvim_list_bufs()) do
    vim.api.nvim_buf_clear_namespace(b, ns, 0, -1)
  end
end

return M

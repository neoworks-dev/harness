-- :NeoAsk: ask the agent without leaving nvim. The question goes to the session's input as if
-- typed in term, which shows it in the chat, and the agent's reply streams into a float here
-- until its turn ends. `q` closes the float.
--
-- On lines (a range or a visual selection) it asks about them, like :Neo does: the question is
-- the `@path:12-30` mention of the lines, then what you asked.
-- The helper (apps/nvim/src/ask.rs) sends the question and streams the reply back.

local A = {}

-- The float the reply streams into: { buf, win }, once asked.
local reply = nil

local function valid(win)
  return win and vim.api.nvim_win_is_valid(win)
end

local function close_reply()
  if reply and valid(reply.win) then
    vim.api.nvim_win_close(reply.win, true)
  end
  reply = nil
end

local function config(height, title)
  local width = math.min(90, vim.o.columns - 6)
  return {
    relative = "editor",
    anchor = "SW",
    row = vim.o.lines - 3,
    col = math.floor((vim.o.columns - width) / 2),
    width = width,
    height = height,
    title = " " .. title .. " ",
    title_pos = "left",
  }
end

--- The float for a reply: markdown, closed with `q`. Replaces the one before.
local function open_reply()
  close_reply()
  local buf = vim.api.nvim_create_buf(false, true)
  vim.bo[buf].filetype = "markdown"
  vim.bo[buf].bufhidden = "wipe"
  local cfg = config(1, "neo …")
  cfg.style = "minimal"
  cfg.border = "rounded"
  local win = vim.api.nvim_open_win(buf, true, cfg)
  vim.wo[win].wrap = true
  vim.wo[win].linebreak = true
  vim.keymap.set("n", "q", close_reply, { buffer = buf, nowait = true, desc = "Close neo's reply" })
  reply = { buf = buf, win = win, title = "neo …" }
end

--- Makes the float as tall as its text, up to most of the screen, and shows the end of it.
local function fit()
  if not (reply and valid(reply.win)) then
    return
  end
  local text = vim.api.nvim_win_text_height(reply.win, {}).all
  local cfg = config(math.max(1, math.min(text, math.floor(vim.o.lines * 0.6))), reply.title)
  vim.api.nvim_win_set_config(reply.win, cfg)
  vim.api.nvim_win_set_cursor(reply.win, { vim.api.nvim_buf_line_count(reply.buf), 0 })
end

local function chunk(text)
  if not (reply and vim.api.nvim_buf_is_valid(reply.buf)) then
    return
  end
  local last = vim.api.nvim_buf_line_count(reply.buf)
  local current = vim.api.nvim_buf_get_lines(reply.buf, last - 1, last, false)[1] or ""
  vim.api.nvim_buf_set_lines(reply.buf, last - 1, last, false, vim.split(current .. text, "\n", { plain = true }))
  reply.title = "neo"
  fit()
end

local function finish(msg)
  if not reply then
    return
  end
  local how = ({ end_turn = "", command = "" })[msg.stop]
  if how == nil then
    how = " (" .. msg.stop:gsub("_", " ") .. (msg.error and (": " .. msg.error) or "") .. ")"
  end
  reply.title = "neo" .. how
  fit()
end

--- A message from the helper: a piece of the reply, its end, or that nothing was sent.
function A.handle(msg)
  if msg.type == "ask_chunk" then
    chunk(msg.text)
  elseif msg.type == "ask_end" then
    finish(msg)
  elseif msg.type == "ask_failed" then
    close_reply()
  end
end

--- A one-line input in a float: `on_submit` gets the text on <CR>; <Esc> or `q` closes it.
local function input(title, on_submit)
  local buf = vim.api.nvim_create_buf(false, true)
  vim.bo[buf].bufhidden = "wipe"
  local width = math.min(70, vim.o.columns - 6)
  local win = vim.api.nvim_open_win(buf, true, {
    relative = "editor",
    row = math.floor(vim.o.lines / 3),
    col = math.floor((vim.o.columns - width) / 2),
    width = width,
    height = 1,
    style = "minimal",
    border = "rounded",
    title = " " .. title .. " ",
    title_pos = "left",
  })
  local function close()
    vim.cmd("stopinsert")
    if valid(win) then
      vim.api.nvim_win_close(win, true)
    end
  end
  vim.keymap.set({ "i", "n" }, "<CR>", function()
    local text = vim.trim(vim.api.nvim_buf_get_lines(buf, 0, 1, false)[1] or "")
    close()
    if text ~= "" then
      on_submit(text)
    end
  end, { buffer = buf })
  vim.keymap.set({ "i", "n" }, "<Esc>", close, { buffer = buf })
  vim.keymap.set("n", "q", close, { buffer = buf })
  vim.cmd("startinsert")
end

--- Asks `question` (when empty, in an input float), about lines `range` = { from, to } of the
--- current buffer if given. The reply streams into a float.
function A.ask(question, range)
  local neo = require("neo")
  local origin = vim.api.nvim_get_current_win()
  local file = vim.api.nvim_buf_get_name(0)
  local function send(text)
    if range then
      -- The lines are those of the buffer asked from, not of the input float.
      text = vim.api.nvim_win_call(origin, function()
        return neo.mention(range[1], range[2], text)
      end)
    end
    neo.start()
    neo.write({ type = "ask", text = text, file = file })
    -- A command (`/model`) has no reply to show.
    if not text:match("^%s*/") then
      open_reply()
    end
  end
  if vim.trim(question or "") ~= "" then
    send(vim.trim(question))
  else
    input("Ask neo" .. (range and " about these lines" or ""), send)
  end
end

return A

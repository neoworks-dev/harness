-- The chat beside the code: `neo` (term) in a split on the right, so asking about code and
-- going back to it is one key, not another window of the desktop.
--
-- `toggle` opens it (starting neo in nvim's folder the first time), moves the focus between it
-- and the code, and is the same key in every mode. Closing the split hides the chat; neo keeps
-- running, and the next toggle brings it back as it was. Quitting neo closes it.

local C = {}

local buf = nil
local job = nil

local function neo()
  return require("neo")
end

local function running()
  return buf ~= nil and vim.api.nvim_buf_is_valid(buf) and job ~= nil
end

--- The window showing the chat in this tab, if any.
local function window()
  if not running() then
    return nil
  end
  for _, w in ipairs(vim.api.nvim_tabpage_list_wins(0)) do
    if vim.api.nvim_win_get_buf(w) == buf then
      return w
    end
  end
end

local function open_window()
  local cfg = neo().config.chat
  local width = math.max(math.floor(vim.o.columns * (cfg.width or 0.4)), 40)
  local w = vim.api.nvim_open_win(buf, true, { split = "right", win = -1, width = width })
  vim.wo[w].winfixwidth = true
  vim.wo[w].number = false
  vim.wo[w].relativenumber = false
  vim.wo[w].signcolumn = "no"
  return w
end

local function start()
  buf = vim.api.nvim_create_buf(false, true)
  vim.bo[buf].bufhidden = "hide"
  local w = open_window()
  vim.api.nvim_win_call(w, function()
    job = vim.fn.jobstart(neo().config.chat.cmd, {
      term = true,
      cwd = vim.fn.getcwd(),
      on_exit = function()
        local gone = buf
        buf, job = nil, nil
        vim.schedule(function()
          if gone and vim.api.nvim_buf_is_valid(gone) then
            vim.api.nvim_buf_delete(gone, { force = true })
          end
        end)
      end,
    })
  end)
  if job <= 0 then
    vim.notify("neo: can't run " .. tostring(neo().config.chat.cmd[1]), vim.log.levels.ERROR)
    vim.api.nvim_buf_delete(buf, { force = true })
    buf, job = nil, nil
    return nil
  end
  vim.api.nvim_buf_set_name(buf, "neo://chat")
  -- The same key goes back to the code from inside the chat.
  vim.keymap.set("t", neo().config.chat.key, C.toggle, { buffer = buf, desc = "Back to the code" })
  return w
end

--- Into the chat's prompt: shown (started the first time) and focused, typing into it.
function C.focus()
  local w = window()
  if not w then
    w = running() and open_window() or start()
  end
  if not w then
    return
  end
  vim.api.nvim_set_current_win(w)
  vim.cmd.startinsert()
end

--- Back to the code: the window code was last in.
function C.back()
  local w = neo().code_window()
  if w then
    vim.cmd.stopinsert()
    vim.api.nvim_set_current_win(w)
  end
end

--- The one key: into the chat from anywhere, back to the code from the chat.
function C.toggle()
  local w = window()
  if w and vim.api.nvim_get_current_win() == w then
    C.back()
  else
    C.focus()
  end
end

--- Hides the chat; neo keeps running.
function C.hide()
  local w = window()
  if w then
    vim.api.nvim_win_close(w, false)
  end
end

--- After `:Neo`: the chat's prompt has the lines, so go there if the chat runs in this nvim.
function C.focus_if_running()
  if running() then
    C.focus()
  end
end

--- Whether the chat runs in this nvim, and its terminal buffer.
function C.state()
  return { running = running(), shown = window() ~= nil, buf = buf }
end

return C

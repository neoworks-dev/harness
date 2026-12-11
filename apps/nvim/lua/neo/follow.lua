-- Follow mode: while it is on, a window of its own shows each file the agent reads or edits, at
-- the line, as it works. The window is beside the code and never takes the focus; closing it
-- or `:NeoFollow` again stops following.

local F = {}

local ns = vim.api.nvim_create_namespace("neo-follow")
F.on = false
local win = nil

vim.api.nvim_set_hl(0, "NeoFollowed", { default = true, link = "CursorLine" })

local function window(buf)
  if win and vim.api.nvim_win_is_valid(win) then
    vim.api.nvim_win_set_buf(win, buf)
    return win
  end
  win = vim.api.nvim_open_win(buf, false, { split = "right", win = vim.api.nvim_get_current_win() })
  vim.wo[win].winbar = "%#Comment# neo follows the agent "
  vim.api.nvim_create_autocmd("WinClosed", {
    pattern = tostring(win),
    once = true,
    callback = function()
      win = nil
      if F.on then
        F.toggle()
      end
    end,
  })
  return win
end

--- The agent is at `path`, `line`: show it there.
function F.show(path, line)
  if not F.on or vim.fn.filereadable(path) == 0 then
    return
  end
  local buf = vim.fn.bufadd(path)
  vim.fn.bufload(buf)
  vim.bo[buf].buflisted = true
  local w = window(buf)
  local last = vim.api.nvim_buf_line_count(buf)
  local at = math.min(math.max(line or 1, 1), last)
  vim.api.nvim_win_set_cursor(w, { at, 0 })
  vim.api.nvim_win_call(w, function()
    vim.cmd("normal! zz")
  end)
  for _, b in ipairs(vim.api.nvim_list_bufs()) do
    vim.api.nvim_buf_clear_namespace(b, ns, 0, -1)
  end
  vim.api.nvim_buf_set_extmark(buf, ns, at - 1, 0, { line_hl_group = "NeoFollowed" })
end

function F.toggle()
  local neo = require("neo")
  neo.start()
  F.on = not F.on
  neo.write({ type = "follow", on = F.on })
  if not F.on then
    if win and vim.api.nvim_win_is_valid(win) then
      local w = win
      win = nil
      vim.api.nvim_win_close(w, false)
    end
    vim.notify("neo: stopped following", vim.log.levels.INFO)
  end
end

return F

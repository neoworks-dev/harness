-- Picking the session this nvim works with: `:NeoSessions` lists the sessions (this folder's
-- first) and the pick becomes the one `:Neo` sends to, the statusline shows, and term shows too.
--
-- The helper answers `{"type":"sessions"}` with the list (see apps/nvim/src/sessions.rs) and takes
-- the pick as `{"type":"pin","session","show":true}`.

local S = {}

local function label(s)
  local title = s.title
  if not title or title == "" then
    title = "(" .. s.id:sub(1, 8) .. ")"
  end
  return ("%s  %s  %s  %s"):format(title, vim.fn.fnamemodify(s.cwd, ":~"), s.state, s.ago)
end

--- Asks the helper for the sessions; `show` runs when they arrive.
function S.pick()
  local neo = require("neo")
  neo.start()
  neo.write({ type = "sessions" })
end

--- The helper's list: `vim.ui.select` over it, plus the way back to the folder's session when
--- another is picked now.
function S.show(msg)
  local choices = {}
  if msg.pinned then
    table.insert(choices, { back = true })
  end
  for _, s in ipairs(msg.sessions or {}) do
    table.insert(choices, s)
  end
  if #choices == 0 then
    return vim.notify("neo: no sessions", vim.log.levels.INFO)
  end
  vim.ui.select(choices, {
    prompt = "neo session",
    format_item = function(s)
      if s.back then
        return "Back to this folder's session"
      end
      local mark = s.id == msg.current and "* " or "  "
      return mark .. label(s)
    end,
  }, function(choice)
    if not choice then
      return
    end
    -- The way back has no session in the message: the folder's.
    require("neo").write({ type = "pin", session = choice.id, show = true })
  end)
end

return S

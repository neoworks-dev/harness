-- The statusline: what the session nvim works with is doing, and how many of the agent's changes
-- are left to review here.
--
-- The helper sends `status` messages (see apps/nvim/src/status.rs) whenever the session nvim works
-- with changes what this shows. `require("neo").statusline()` is for a statusline component, e.g.
-- lualine's `{ function() return require("neo").statusline() end }`.

local S = {}

-- The last `status` message, or nil when no session works in nvim's folder.
local state = nil
local pending = false

--- Draws the statusline again (once, after what is happening now is done).
function S.redraw()
  if pending then
    return
  end
  pending = true
  vim.schedule(function()
    pending = false
    vim.cmd("redrawstatus")
    local lualine = package.loaded["lualine"]
    if lualine and lualine.refresh then
      pcall(lualine.refresh, { place = { "statusline" } })
    end
  end)
end

--- The helper's `status` message (no session in it: none works in nvim's folder).
function S.set(msg)
  state = msg and msg.session and msg or nil
  S.redraw()
end

--- The text for the statusline, e.g. `neo: running, 2 to review`; empty when nvim isn't
--- connected to neo.
function S.line()
  if not require("neo").app then
    return ""
  end
  if not state then
    return "neo"
  end
  local what = state.state or "idle"
  if what == "asking" and (state.asking or 0) > 1 then
    what = ("asking (%d)"):format(state.asking)
  end
  local out = "neo: " .. what
  local review = require("neo.review").count()
  if review > 0 then
    out = out .. ", " .. review .. " to review"
  end
  return out
end

return S

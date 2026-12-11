-- The agent's findings on code (a review, problems it found) as nvim diagnostics, in a namespace
-- of their own with the source `neo`: the user sees them in the code, in the diagnostics
-- float and list, and steps through them with `]d`.
--
-- The tools `diagnostics` and `clear_diagnostics` (see apps/nvim/src/main.rs) run `set` and
-- `clear`, with the path already resolved.

local D = {}

local ns = vim.api.nvim_create_namespace("neo-diagnostics")

local severities = {
  error = vim.diagnostic.severity.ERROR,
  warning = vim.diagnostic.severity.WARN,
  info = vim.diagnostic.severity.INFO,
  hint = vim.diagnostic.severity.HINT,
}

--- One finding as a diagnostic of `buf`: lines and columns from 1 (the end column included), cut
--- to what the buffer has.
local function diagnostic(buf, last, item)
  local severity = severities[item.severity or "warning"]
  if not severity then
    error("unknown severity " .. tostring(item.severity) .. ": use error, warning, info or hint")
  end
  local lnum = math.min(math.max(item.line, 1), last)
  local end_lnum = math.min(math.max(item.end_line or lnum, lnum), last)
  local text = vim.api.nvim_buf_get_lines(buf, end_lnum - 1, end_lnum, false)[1] or ""
  local col = math.min(math.max((item.col or 1) - 1, 0), #text)
  local end_col = math.min(item.end_col or #text, #text)
  if end_lnum == lnum then
    end_col = math.max(end_col, col)
  end
  return {
    lnum = lnum - 1,
    end_lnum = end_lnum - 1,
    col = col,
    end_col = end_col,
    severity = severity,
    message = item.message or "",
    source = "neo",
  }
end

--- Sets `p.items` as the diagnostics of the file at `path`, instead of those set before unless
--- `p.add`. Loads the file if no buffer has it.
function D.set(p, path)
  if vim.fn.filereadable(path) == 0 then
    error("no such file: " .. path)
  end
  local buf = vim.fn.bufadd(path)
  vim.fn.bufload(buf)
  vim.bo[buf].buflisted = true
  local last = vim.api.nvim_buf_line_count(buf)
  local list = p.add and vim.diagnostic.get(buf, { namespace = ns }) or {}
  local added = 0
  for _, item in ipairs(p.items or {}) do
    table.insert(list, diagnostic(buf, last, item))
    added = added + 1
  end
  vim.diagnostic.set(ns, buf, list)
  return { path = path, added = added, total = #list }
end

--- Takes the agent's diagnostics off the file at `path`, or off every file (no path).
function D.clear(path)
  local cleared = 0
  if path then
    local buf = vim.fn.bufnr(path)
    if buf > 0 then
      cleared = #vim.diagnostic.get(buf, { namespace = ns })
      vim.diagnostic.reset(ns, buf)
    end
  else
    cleared = #vim.diagnostic.get(nil, { namespace = ns })
    vim.diagnostic.reset(ns)
  end
  return { cleared = cleared }
end

return D

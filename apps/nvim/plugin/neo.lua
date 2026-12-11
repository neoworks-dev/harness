if vim.g.loaded_neo then
  return
end
vim.g.loaded_neo = true

-- :Neo [text]      the line, or the lines of a range or visual selection, into term's prompt
-- :NeoClear        takes away what the agent highlighted
-- :NeoStart / :NeoStop
vim.api.nvim_create_user_command("Neo", function(a)
  require("neo").send(a.line1, a.line2, a.args)
end, { range = true, nargs = "*", desc = "Send the lines to neo's prompt in term" })
vim.api.nvim_create_user_command("NeoClear", function()
  require("neo").clear()
end, { desc = "Clear what the agent highlighted" })
vim.api.nvim_create_user_command("NeoStart", function()
  require("neo").start()
end, { desc = "Connect this nvim to neo" })
vim.api.nvim_create_user_command("NeoStop", function()
  require("neo").stop()
end, { desc = "Disconnect this nvim from neo" })

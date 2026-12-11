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
-- Reviewing the agent's edits: the change under the cursor, or all in the buffer.
local review = function(name, fn, desc)
  vim.api.nvim_create_user_command(name, function()
    require("neo.review")[fn]()
  end, { desc = desc })
end
review("NeoKeep", "keep", "Keep the agent's change under the cursor")
review("NeoRevert", "revert", "Revert the agent's change under the cursor")
review("NeoKeepAll", "keep_all", "Keep all of the agent's changes in this file")
review("NeoRevertAll", "revert_all", "Revert all of the agent's changes in this file")
review("NeoReview", "list", "The agent's changes to review, in the quickfix list")
vim.api.nvim_create_user_command("NeoNext", function()
  require("neo.review").jump(1)
end, { desc = "Next change of the agent's" })
vim.api.nvim_create_user_command("NeoPrev", function()
  require("neo.review").jump(-1)
end, { desc = "Previous change of the agent's" })
vim.api.nvim_create_user_command("NeoFollow", function()
  require("neo.follow").toggle()
end, { desc = "Follow the agent: show each file it reads or edits" })
vim.api.nvim_create_user_command("NeoStart", function()
  require("neo").start()
end, { desc = "Connect this nvim to neo" })
vim.api.nvim_create_user_command("NeoStop", function()
  require("neo").stop()
end, { desc = "Disconnect this nvim from neo" })

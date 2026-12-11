# neo for Neovim

Write code in nvim and talk to the agent in term, beside it.

- **Ask about code:** select lines and press `<leader>aa` (`:Neo`). `@src/parse.ts:12-30` lands in term's prompt for you to finish and send, with the diagnostics on those lines and, if the file has unsaved changes, the lines themselves. It goes to the session working in the file's folder (the innermost one, so a worktree's over its repo's), whichever session the agent is in.
- **Review the agent's edits here:** a file the agent changes reloads with what changed highlighted, the lines it replaced shown above. Keep or revert each change. A revert writes the file back and tells the agent at its next turn. If you have unsaved changes in the file, you get a warning instead and your buffer stays.
- **Follow the agent:** `:NeoFollow` opens a window beside your code that shows each file the agent reads or edits, at the line, as it works. Your cursor stays where it is.
- **The agent shows you code:** it moves your window to the place it is talking about, highlights the lines and puts a note beside them. For several places it fills the quickfix list for you to step through with `]q`.
- **The agent sees what you see:** your file and cursor, the lines in sight and your selection, so "this" means what you are looking at.
- **Term opens files here:** `<leader>e` on a file in term shows it in nvim instead of handing term's screen to `$EDITOR`.

It works whatever the layout: term in nvim's `:terminal`, or nvim and term in tmux or WezTerm splits.

## Install

```sh
task build:nvim            # bin/neo-nvim
```

lazy.nvim, in `~/.config/nvim/lua/plugins/neo.lua`:

```lua
return {
  dir = "~/Documents/neoworks/neoworks-harness/apps/nvim",
  name = "neo",
  lazy = false, -- connects at startup, so the agent can show you code before you ask
  config = function()
    require("neo").setup()
  end,
  keys = {
    { "<leader>aa", ":Neo<cr>", mode = { "n", "x" }, desc = "Ask neo about this" },
    { "<leader>af", "<cmd>NeoFollow<cr>", desc = "Follow the agent" },
    { "<leader>ak", "<cmd>NeoKeep<cr>", desc = "Keep the agent's change" },
    { "<leader>ar", "<cmd>NeoRevert<cr>", desc = "Revert the agent's change" },
    { "<leader>aK", "<cmd>NeoKeepAll<cr>", desc = "Keep all its changes in the file" },
    { "<leader>aR", "<cmd>NeoRevertAll<cr>", desc = "Revert all its changes in the file" },
    { "<leader>an", "<cmd>NeoNext<cr>", desc = "Next change of the agent's" },
    { "<leader>ap", "<cmd>NeoPrev<cr>", desc = "Previous change of the agent's" },
    { "<leader>al", "<cmd>NeoReview<cr>", desc = "The agent's changes to review" },
    { "<leader>ax", "<cmd>NeoClear<cr>", desc = "Clear neo's highlights" },
  },
}
```

The plugin finds the helper in the repo's `bin/` or `target/`, else `neo-nvim` on the PATH, or `setup({ cmd = { "/path/to/neo-nvim" } })`. It connects when nvim starts (`autostart = false` waits for the first `:Neo`); `review = false` and `diagnostics = false` turn those off. The daemon has to be running (`neo up`).

## Commands

|                                 |                                                                                |
| ------------------------------- | ------------------------------------------------------------------------------ |
| `:Neo [question]`               | The line, or the range or selection, into term's prompt; the question after it |
| `:NeoKeep` / `:NeoRevert`       | The agent's change under the cursor                                            |
| `:NeoKeepAll` / `:NeoRevertAll` | All of its changes in the file                                                 |
| `:NeoNext` / `:NeoPrev`         | Move between its changes                                                       |
| `:NeoReview`                    | Every change still to review, in the quickfix list                             |
| `:NeoFollow`                    | Follow the agent, or stop                                                      |
| `:NeoClear`                     | Takes away what the agent highlighted                                          |
| `:NeoStart` / `:NeoStop`        | Connect and disconnect                                                         |

Highlights: `NeoShown` (the lines shown, `Visual`), `NeoNote` (the note), `NeoAdded` and `NeoRemoved` (a change to review, `DiffAdd` and `DiffDelete`), `NeoFollowed` (the agent's line in follow mode, `CursorLine`).

Saving a file tells the other apps (`file.changed`), not the agent: it reads a file again before editing it.

## How it works

`neo-nvim` is a neo app like term: the plugin starts it as a job and the two speak JSON lines (see `src/main.rs`). It registers `nvim` (`nvim-2`… for more) with the tools `show`, `locations` and `view` and a skill that tells the agent how to work beside you. `:Neo` sends `app.draft`, which the daemon passes to term as `session.draft`. A revert sends `app.note`, which the agent reads at its next turn. Follow mode subscribes to the session and reads where each tool call is (`src/follow.rs`).

`cargo build -p neo-nvim && bun run apps/nvim/test/e2e.ts` runs all of it end to end against a headless nvim and a test daemon.

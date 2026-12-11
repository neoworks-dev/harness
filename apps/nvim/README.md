# neo for Neovim

Write code in nvim and talk to the agent in term, beside it.

- **Ask about code:** select lines and run `:Neo`. `@src/parse.ts:12-30` lands in term's prompt for you to finish and send. A file with unsaved changes sends the lines too. It goes to the session working in the file's folder (the innermost one, so a worktree's over its repo's), whichever session the agent is in.
- **The agent shows you code:** it moves your window to the place it is talking about, highlights the lines and puts a note beside them. For several places it fills the quickfix list for you to step through with `]q`.
- **The agent sees what you see:** your file and cursor, the lines in sight and your selection, so "this" means what you are looking at.
- **Term opens files here:** `<leader>e` on a file in term shows it in nvim instead of handing term's screen to `$EDITOR`.
- **Both of you edit:** a file the agent changes reloads in nvim. If you have unsaved changes in it, you get a warning instead and your buffer stays. Saving a file tells the agent.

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
    { "<leader>ax", "<cmd>NeoClear<cr>", desc = "Clear neo's highlights" },
  },
}
```

The plugin finds the helper in the repo's `bin/` or `target/`, else `neo-nvim` on the PATH, or `setup({ cmd = { "/path/to/neo-nvim" } })`. It connects when nvim starts (`autostart = false` waits for the first `:Neo`). The daemon has to be running (`neo up`).

## Commands

|                          |                                                                                |
| ------------------------ | ------------------------------------------------------------------------------ |
| `:Neo [question]`        | The line, or the range or selection, into term's prompt; the question after it |
| `:NeoClear`              | Takes away what the agent highlighted                                          |
| `:NeoStart` / `:NeoStop` | Connect and disconnect                                                         |

Highlights: `NeoShown` (the lines shown, linked to `Visual`) and `NeoNote` (the note).

## How it works

`neo-nvim` is a neo app like term: the plugin starts it as a job and the two speak JSON lines (see `src/main.rs`). It registers `nvim` (`nvim-2`… for more) with the tools `show`, `locations` and `view` and a skill that tells the agent how to work beside you. `:Neo` sends `app.draft`, which the daemon passes to term as `session.draft`.

`bun run apps/nvim/test/e2e.ts` runs all of it end to end against a headless nvim and a test daemon (build the helper first).

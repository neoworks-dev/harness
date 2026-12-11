# neo for Neovim

Write code in nvim and talk to the agent in term, beside it.

- **The chat beside the code:** `<C-.>` (`:NeoChat`) runs term (`neo`) in a split on the right, started in nvim's folder the first time, and the same key moves you between it and your code. `:NeoChatHide` hides it; it keeps running, and `<C-.>` brings it back as it was. Quitting term closes it.
- **Ask about code:** select lines and press `<leader>aa` (`:Neo`). `@src/parse.ts:12-30` lands in term's prompt for you to finish and send (the chat beside the code takes you there), with the diagnostics on those lines and, if the file has unsaved changes, the lines themselves. It goes to the session working in the file's folder (the innermost one, so a worktree's over its repo's), whichever session the agent is in.
- **Review the agent's edits here:** a file the agent changes reloads with what changed highlighted, the lines it replaced shown above. Keep or revert each change. A revert writes the file back and tells the agent at its next turn. If you have unsaved changes in the file, you get a warning instead and your buffer stays.
- **Ask in a float:** `:NeoAsk` (`<leader>aq`) opens a small input, sends what you type to the session as your message, and streams the agent's reply into a float beside your code (`q` closes it). On a selection it asks about those lines, the same `@path:12-30` as `:Neo`. The chat in term shows the question and the answer as usual.
- **Answer its edits here:** when the agent's edit waits for you, nvim tells you and `:NeoWaiting` (`<leader>aj`) goes to it. With approvals on `ask` the change it proposes shows in the file (the lines it would replace marked, the new ones under them) and nothing is written; `:NeoAllow` (`<leader>ay`) lets it go ahead, `:NeoDeny` (`<leader>ad`) turns it down. With `review` or `edits` the edit is written already and the same two keep it or put the file back. It is the same answer as the card's buttons in term, which then shows nvim answered it; an answer given in term takes the proposal out of nvim. Questions that aren't about an edit (a command to run) stay in term.
- **Follow the agent:** `:NeoFollow` opens a window beside your code that shows each file the agent reads or edits, at the line, as it works. Your cursor stays where it is.
- **The agent shows you code:** it moves your window to the place it is talking about, highlights the lines and puts a note beside them. For several places it fills the quickfix list for you to step through with `]q`.
- **The agent sees what you see:** your file and cursor, the lines in sight and your selection, so "this" means what you are looking at.
- **Term opens files here:** `<leader>e` on a file in term shows it in nvim instead of handing term's screen to `$EDITOR`.
- **The statusline knows the agent:** `require("neo").statusline()` says whether the session nvim works with is running, waiting for you (asking) or idle, and how many of the agent's changes are left to review here.
- **Pick the session:** `:NeoSessions` lists the sessions, this folder's first, and the one you pick is what `:Neo` sends to and the statusline shows. term switches to it too.
- **The agent's review as diagnostics:** ask it to review the code open in nvim and it puts its findings in the code as diagnostics (source `neo`), for you to step through with `]d`; the explanation stays in the chat.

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
    { "<C-.>", "<cmd>NeoChat<cr>", mode = { "n", "i", "x" }, desc = "neo chat / back to code" },
    { "<leader>ac", "<cmd>NeoChatHide<cr>", desc = "Hide the neo chat" },
    { "<leader>aa", ":Neo<cr>", mode = { "n", "x" }, desc = "Ask neo about this" },
    { "<leader>aq", ":NeoAsk<cr>", mode = { "n", "x" }, desc = "Ask neo in a float" },
    { "<leader>aj", "<cmd>NeoWaiting<cr>", desc = "Go to the edit waiting for you" },
    { "<leader>ay", "<cmd>NeoAllow<cr>", desc = "Allow the agent's edit" },
    { "<leader>ad", "<cmd>NeoDeny<cr>", desc = "Turn the agent's edit down" },
    { "<leader>af", "<cmd>NeoFollow<cr>", desc = "Follow the agent" },
    { "<leader>ak", "<cmd>NeoKeep<cr>", desc = "Keep the agent's change" },
    { "<leader>ar", "<cmd>NeoRevert<cr>", desc = "Revert the agent's change" },
    { "<leader>aK", "<cmd>NeoKeepAll<cr>", desc = "Keep all its changes in the file" },
    { "<leader>aR", "<cmd>NeoRevertAll<cr>", desc = "Revert all its changes in the file" },
    { "<leader>an", "<cmd>NeoNext<cr>", desc = "Next change of the agent's" },
    { "<leader>ap", "<cmd>NeoPrev<cr>", desc = "Previous change of the agent's" },
    { "<leader>al", "<cmd>NeoReview<cr>", desc = "The agent's changes to review" },
    { "<leader>ax", "<cmd>NeoClear<cr>", desc = "Clear neo's highlights" },
    { "<leader>as", "<cmd>NeoSessions<cr>", desc = "Pick the neo session" },
  },
}
```

The statusline, with lualine (LazyVim's), in `~/.config/nvim/lua/plugins/neo-statusline.lua`:

```lua
return {
  "nvim-lualine/lualine.nvim",
  opts = function(_, opts)
    table.insert(opts.sections.lualine_x, 1, {
      function()
        return require("neo").statusline()
      end,
      cond = function()
        return require("neo").statusline() ~= ""
      end,
    })
  end,
}
```

It reads `neo: running, 2 to review`, `neo: asking` or `neo: idle`; just `neo` when no session works in nvim's folder and nothing at all when nvim isn't connected.

The plugin finds the helper in the repo's `bin/` or `target/`, else `neo-nvim` on the PATH, or `setup({ cmd = { "/path/to/neo-nvim" } })`. It connects when nvim starts (`autostart = false` waits for the first `:Neo`); `review = false` and `diagnostics = false` turn those off. `chat = { cmd = …, width = 0.4, key = "<C-.>" }` sets what runs in the chat (the repo's `bin/neo`, else `neo` on the PATH), its share of the width, and the key that goes back to the code from inside it. The daemon has to be running (`neo up`).

## Commands

|                                 |                                                                                                  |
| ------------------------------- | ------------------------------------------------------------------------------------------------ |
| `:NeoChat`                      | The chat beside the code: open it and go there, or back to the code                              |
| `:NeoChatHide`                  | Hide the chat; it keeps running                                                                  |
| `:Neo [question]`               | The line, or the range or selection, into term's prompt; the question after it                   |
| `:NeoAsk [question]`            | Ask the agent in a float (no question: an input opens); on a range, about it                     |
| `:NeoWaiting`                   | Go to the agent's edit that waits for your answer, then on to the next change                    |
| `:NeoAllow[!]` / `:NeoDeny`     | Answer it: let it go ahead or keep it / turn it down or put the file back (`!`: for the session) |
| `:NeoKeep` / `:NeoRevert`       | The agent's change under the cursor                                                              |
| `:NeoKeepAll` / `:NeoRevertAll` | All of its changes in the file                                                                   |
| `:NeoNext` / `:NeoPrev`         | Move between its changes                                                                         |
| `:NeoReview`                    | Every change still to review, in the quickfix list                                               |
| `:NeoFollow`                    | Follow the agent, or stop                                                                        |
| `:NeoClear`                     | Takes away what the agent highlighted                                                            |
| `:NeoSessions`                  | Pick the session nvim works with (term shows it too), or go back to the folder's                 |
| `:NeoDiagnosticsClear`          | Takes away the diagnostics the agent set                                                         |
| `:NeoStart` / `:NeoStop`        | Connect and disconnect                                                                           |

Highlights: `NeoShown` (the lines shown, `Visual`), `NeoNote` (the note), `NeoAdded` and `NeoRemoved` (a change to review, `DiffAdd` and `DiffDelete`), `NeoFollowed` (the agent's line in follow mode, `CursorLine`).

Saving a file tells the other apps (`file.changed`), not the agent: it reads a file again before editing it.

## How it works

`neo-nvim` is a neo app like term: the plugin starts it as a job and the two speak JSON lines (see `src/main.rs`). It registers `nvim` (`nvim-2`… for more) with the tools `show`, `locations`, `view`, `diagnostics` and `clear_diagnostics` and a skill that tells the agent how to work beside you. `:Neo` sends `app.draft`, which the daemon passes to term as `session.draft`. A revert sends `app.note`, which the agent reads at its next turn. The helper watches the session nvim works with from startup (`src/watch.rs`): it subscribes to it, and again to another when you pin one, when the session goes away or one appears in nvim's folder. A session nobody has written in isn't subscribed until you do (or follow mode asks for it), so term still drops it. Its events feed follow mode, which reads where each tool call is (`src/follow.rs`), the edits waiting for you (`src/approvals.rs`: a `permission_request` with a diff, or the turn's review `choice`, answered with `neo.permit` or `neo.choose` like a press of the card's button) and `:NeoAsk` (`src/ask.rs`: your message goes in as `session.input`, the reply is the main agent's `agent_message_chunk`s of that turn).

The statusline comes from `session.changed`, which every client gets: the helper keeps the sessions from it and tells nvim when what the statusline shows changes (`src/status.rs`). Picking a session in `:NeoSessions` pins it for this nvim and moves the agent's focus to it, in the app the agent is in; term follows the agent's focus (`src/sessions.rs`). The agent's `diagnostics` tool sets diagnostics in a namespace of its own (`lua/neo/diagnostics.lua`).

`cargo build -p neo-nvim && bun run apps/nvim/test/e2e.ts` runs all of it end to end against a headless nvim and a test daemon.

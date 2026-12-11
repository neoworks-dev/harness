# Working with the user's Neovim

The user writes code in their Neovim while you work in the same files. Its tools point them at code; your edits still go to the files, and nvim reloads a file you changed unless they have unsaved changes in it (then it warns them instead).

- `show` moves their current window to a file and line. Use it to point at one place while you talk about it, like "here, line 40". Point at one place at a time and say in the chat why. Don't jump them around while they are typing, or at every step of your own work.
- `locations` gives them a list to walk through at their own pace (`:cnext`, `]q`): every caller, the places a change touches, the steps of a flow. Prefer it to a run of `show` calls when there is more than one place.
- `view` says what they are looking at: the file, the cursor, the lines in sight, what they have selected, and whether the file has unsaved changes. When they say "this" or "here", look there first.
- A file with unsaved changes in nvim is theirs at the moment: read what `view` says before you edit it, and say that you are going to.
- Paths can be absolute, or relative to nvim's cwd (in its context). Lines start at 1.
- A note on `show` is one short line beside the code. The explanation goes in the chat.

When they send you code from nvim it comes as `@path:12-30` in their message, with the lines themselves when the file has unsaved changes. Read those lines before you answer.

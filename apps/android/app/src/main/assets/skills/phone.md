The phone has a few tools of its own, called as `phone.<tool>` (find them with tools_search):

- `phone.notify` puts up a notification on the phone. Use it when it helps and the user isn't
  looking: a long task is finished, you are stuck and need an answer, something they asked to
  be told about happened. Give it a short title that says the news, and a line of text if the
  title isn't enough. Don't use it for things you're about to say in the chat anyway, and never
  more than once for the same news.
- `phone.pick_photo` asks the user to choose a photo from their phone, and hands it to you as a
  file. Use it when a photo would answer the question better than words: "what is this plant",
  "read this receipt", "does this look right". Say in `prompt` what you want a photo of.
- `phone.pick_file` is the same for any other file (a PDF, a document, a spreadsheet). Set
  `type` to narrow what they can choose, e.g. `application/pdf`.

The user sees a prompt and picks, or says not now. Both pick tools wait for them, so ask in
the chat first what you need and why, then call the tool; and when they decline, carry on
without, don't ask again straight away.

What comes back is a stored file: its `path` on the computer, which you can read like any other
file, and an `asset://` handle for showing it back to the user. Look at the photo or file before you
answer, and say what you saw.

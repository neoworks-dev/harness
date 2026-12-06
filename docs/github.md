# GitHub over the bus

Clients that aren't on the machine with the repo (the phone) work with GitHub through the daemon. The daemon runs `neo-github`, a binary of the `neo-github` crate (`crates/github`), which runs `gh` in the repo's directory and answers in the same JSON the desktop app gets. One implementation: the crate's command layer, used by the desktop app in process and by the daemon through the binary.

## The bus

```jsonc
// client → daemon
{ "topic": "github.call", "id": "7", "payload": { "cwd": "/home/me/site", "command": "issue", "args": { "repo": "acme/site", "number": 12 } } }
// daemon → client
{ "topic": "github.result", "id": "7", "payload": { "value": { /* the command's answer */ } } }
```

A failure is `bus.error` `bad_request` whose message starts with its kind: `GhMissing: …` (no `gh`), `NotRepo: …` (`cwd` is not a GitHub repo), `NotAuth: …` (`gh auth login` needed), `GhFailed: …` (anything else, with gh's message). `gh` goes over the network: clients wait up to 30 s.

## The binary

`neo-github` reads one JSON object `{ "cwd", "command", "args" }` on stdin and writes one line on stdout: `{ "ok": <value> }` or `{ "error": { "kind": "NotAuth", "message": "…" } }`. Exit 0 either way; non-zero only when stdin isn't that object.

## Commands

Every command but `repo`, `viewer`, `issue_types`, `org_fields` and `projects` takes `repo` (`owner/name`); those three take only `owner` (`set_field` takes both). `kind` is `"issue"` or `"pr"`. Names in camelCase; values as in `crates/github/src/model.rs` (serialized camelCase).

### Reading

| command        | args                                     | value                                                                                 |
| -------------- | ---------------------------------------- | ------------------------------------------------------------------------------------- |
| `repo`         | —                                        | `"owner/name"` of `cwd`                                                               |
| `viewer`       | —                                        | the login `gh` is logged in as                                                        |
| `issues`/`prs` | `all?: bool` (closed too), `query?: str` | `Summary[]`                                                                           |
| `issue`/`pr`   | `number`                                 | `Detail` (a PR's with `reviewComments`, `checks`, `files`, `headSha`, `base`, `head`) |
| `pr_diff`      | `number`                                 | the unified diff, a string                                                            |
| `labels`       | —                                        | `Label[]`                                                                             |
| `people`       | —                                        | `Person[]` (who can be assigned)                                                      |
| `milestones`   | —                                        | `string[]`                                                                            |
| `issue_types`  | `owner`                                  | `string[]`                                                                            |
| `org_fields`   | `owner`                                  | `OrgField[]` (`id`, `name`, `dataType`, `options`)                                    |
| `field_values` | `number`                                 | `[name, value][]`: the issue's organization fields                                    |
| `projects`     | `owner`                                  | `string[]`                                                                            |
| `file_at`      | `ref`, `path`                            | the file's text at that commit or branch                                              |
| `job_log`      | `job`, `failed?: bool`                   | a check job's log, a string                                                           |

### Writing

Each answers `null`, except `react` (whether the reaction is on now).

| command          | args                                                                                                                                                                                       |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `comment`        | `kind`, `number`, `body`                                                                                                                                                                   |
| `close`          | `kind`, `number`, `reason?: "completed" \| "not planned" \| "duplicate"`, `duplicateOf?: number`                                                                                           |
| `reopen`         | `kind`, `number`                                                                                                                                                                           |
| `react`          | `number` (the item) or `comment` (a comment's `id`), `content` (`+1`, `heart`, …)                                                                                                          |
| `edit`           | `kind`, `number`, any of: `title`, `addLabels`, `removeLabels`, `addAssignees`, `removeAssignees`, `milestone` / `issueType` (a name, or `null` to clear), `addProjects`, `removeProjects` |
| `edit_body`      | `kind`, `number`, `body`                                                                                                                                                                   |
| `edit_comment`   | `id`, `body`                                                                                                                                                                               |
| `review_comment` | `number`, `sha` (the PR's `headSha`), `path`, `start`, `end` (lines of the new version, or of the old one with `old: true`), `body`                                                        |
| `set_field`      | `number`, `owner`, `field` (an `OrgField`'s `id`), `value`                                                                                                                                 |

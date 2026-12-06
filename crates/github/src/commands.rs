//! The commands of GitHub over JSON: a command name and its arguments in, a JSON value out.
//! The desktop app calls [`run`] in process; the `neo-github` binary, which the daemon runs for
//! clients that are not on this machine (docs/github.md), calls it with what it reads on stdin.

use std::path::Path;

use serde::Serialize;
use serde_json::{Value, json};

use crate::fetch::{self, LineComment};
use crate::gh::{Changes, CloseReason, Gh, GhError, ReactOn};
use crate::model::Kind;

/// Why a command failed. `kind` is `GhMissing`, `NotRepo`, `NotAuth`, `GhFailed` (what the user
/// can do about a `gh` failure) or `BadArgs` (the command was asked wrongly).
#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
pub struct Failure {
    pub kind: &'static str,
    pub message: String,
}

impl Failure {
    fn bad(message: impl Into<String>) -> Failure {
        Failure {
            kind: "BadArgs",
            message: message.into(),
        }
    }
}

impl From<GhError> for Failure {
    fn from(error: GhError) -> Failure {
        let kind = match error {
            GhError::Missing => "GhMissing",
            GhError::NotRepo => "NotRepo",
            GhError::NotAuth => "NotAuth",
            GhError::Other(_) => "GhFailed",
        };
        Failure {
            kind,
            message: error.message(),
        }
    }
}

/// What the binary prints: `{"ok": value}` or `{"error": {"kind", "message"}}`.
pub fn envelope(result: Result<Value, Failure>) -> Value {
    match result {
        Ok(value) => json!({ "ok": value }),
        Err(error) => json!({ "error": error }),
    }
}

type Reply = Result<Value, Failure>;

fn text<'a>(args: &'a Value, key: &str) -> Result<&'a str, Failure> {
    args[key]
        .as_str()
        .ok_or_else(|| Failure::bad(format!("missing argument {key}")))
}

fn number(args: &Value, key: &str) -> Result<u64, Failure> {
    args[key]
        .as_u64()
        .ok_or_else(|| Failure::bad(format!("missing argument {key}")))
}

/// A list of names that may be left out.
fn names(args: &Value, key: &str) -> Result<Vec<String>, Failure> {
    match &args[key] {
        Value::Null => Ok(Vec::new()),
        Value::Array(items) => items
            .iter()
            .map(|item| item.as_str().map(String::from))
            .collect::<Option<_>>()
            .ok_or_else(|| Failure::bad(format!("{key} is a list of strings"))),
        _ => Err(Failure::bad(format!("{key} is a list of strings"))),
    }
}

/// A name to set, or `null` to clear it; `None` when the argument is not there.
fn name_or_clear(args: &Value, key: &str) -> Result<Option<Option<String>>, Failure> {
    match args.get(key) {
        None => Ok(None),
        Some(Value::Null) => Ok(Some(None)),
        Some(Value::String(name)) => Ok(Some(Some(name.clone()))),
        Some(_) => Err(Failure::bad(format!("{key} is a name or null"))),
    }
}

fn kind_of(args: &Value) -> Result<Kind, Failure> {
    match text(args, "kind")? {
        "issue" => Ok(Kind::Issue),
        "pr" => Ok(Kind::Pr),
        other => Err(Failure::bad(format!("unknown kind {other}"))),
    }
}

fn json_of<T: Serialize>(value: &T) -> Reply {
    serde_json::to_value(value).map_err(|error| Failure::bad(error.to_string()))
}

fn done<T>(result: Result<T, GhError>) -> Reply {
    result?;
    Ok(Value::Null)
}

fn changes(args: &Value) -> Result<Changes, Failure> {
    let title = match args.get("title") {
        None | Some(Value::Null) => None,
        Some(Value::String(title)) => Some(title.clone()),
        Some(_) => return Err(Failure::bad("title is a string")),
    };
    let changes = Changes {
        add_assignees: names(args, "addAssignees")?,
        remove_assignees: names(args, "removeAssignees")?,
        add_labels: names(args, "addLabels")?,
        remove_labels: names(args, "removeLabels")?,
        milestone: name_or_clear(args, "milestone")?,
        issue_type: name_or_clear(args, "issueType")?,
        add_projects: names(args, "addProjects")?,
        remove_projects: names(args, "removeProjects")?,
        title,
        ..Changes::default()
    };
    if changes.is_empty() {
        return Err(Failure::bad("nothing to change"));
    }
    Ok(changes)
}

/// Runs one command in `cwd` and answers as docs/github.md says.
pub fn run(gh: &dyn Gh, cwd: &Path, command: &str, args: &Value) -> Reply {
    // Most commands act on one repository; the ones about an organization take its `owner`.
    let repo = || text(args, "repo");
    let owner = || text(args, "owner");
    let item = || number(args, "number");
    match command {
        "repo" => Ok(json!(fetch::repo(gh, cwd)?)),
        "viewer" => Ok(json!(fetch::viewer(gh, cwd)?)),
        "issues" | "prs" => {
            let kind = if command == "prs" {
                Kind::Pr
            } else {
                Kind::Issue
            };
            let all = args["all"].as_bool().unwrap_or(false);
            let query = args["query"].as_str().unwrap_or("");
            json_of(&fetch::list(gh, cwd, kind, repo()?, all, query)?)
        }
        "issue" | "pr" => {
            let kind = if command == "pr" {
                Kind::Pr
            } else {
                Kind::Issue
            };
            json_of(&fetch::detail(gh, cwd, kind, repo()?, item()?)?)
        }
        "pr_diff" => Ok(json!(fetch::diff(gh, cwd, repo()?, item()?)?)),
        "labels" => json_of(&fetch::labels(gh, cwd, repo()?)?),
        "people" => json_of(&fetch::people(gh, cwd, repo()?)?),
        "milestones" => json_of(&fetch::milestones(gh, cwd, repo()?)?),
        "issue_types" => json_of(&fetch::issue_types(gh, cwd, owner()?)?),
        "org_fields" => json_of(&fetch::org_fields(gh, cwd, owner()?)?),
        "field_values" => json_of(&fetch::field_values(gh, cwd, repo()?, item()?)?),
        "projects" => json_of(&fetch::projects(gh, cwd, owner()?)?),
        "file_at" => Ok(json!(fetch::file_at(
            gh,
            cwd,
            repo()?,
            text(args, "path")?,
            text(args, "ref")?
        )?)),
        "job_log" => {
            let failed = args["failed"].as_bool().unwrap_or(false);
            Ok(json!(fetch::job_log(
                gh,
                cwd,
                repo()?,
                number(args, "job")?,
                failed
            )?))
        }

        // Writes: each one thing the user pressed a button for. They go through the crate's
        // allowlist (`gh::is_allowed_write`), which the real `gh` runner applies.
        "comment" => {
            let body = text(args, "body")?;
            if body.trim().is_empty() {
                return Err(Failure::bad("the comment is empty"));
            }
            done(fetch::comment(
                gh,
                cwd,
                kind_of(args)?,
                repo()?,
                item()?,
                body,
            ))
        }
        "close" => {
            let reason = match args["reason"].as_str().unwrap_or("completed") {
                "completed" => CloseReason::Completed,
                "not planned" => CloseReason::NotPlanned,
                "duplicate" => CloseReason::Duplicate(number(args, "duplicateOf")?),
                other => return Err(Failure::bad(format!("unknown reason {other}"))),
            };
            done(fetch::close(
                gh,
                cwd,
                kind_of(args)?,
                repo()?,
                item()?,
                reason,
            ))
        }
        "reopen" => done(fetch::reopen(gh, cwd, kind_of(args)?, repo()?, item()?)),
        "react" => {
            let on = match args["comment"].as_u64() {
                Some(id) => ReactOn::Comment(id),
                None => ReactOn::Item(item()?),
            };
            let given = fetch::toggle_reaction(gh, cwd, repo()?, on, text(args, "content")?)?;
            Ok(json!(given))
        }
        "edit" => {
            let changes = changes(args)?;
            done(fetch::edit(
                gh,
                cwd,
                kind_of(args)?,
                repo()?,
                item()?,
                &changes,
            ))
        }
        "edit_body" => done(fetch::edit_body(
            gh,
            cwd,
            kind_of(args)?,
            repo()?,
            item()?,
            text(args, "body")?,
        )),
        "edit_comment" => done(fetch::edit_comment(
            gh,
            cwd,
            repo()?,
            number(args, "id")?,
            text(args, "body")?,
        )),
        "review_comment" => {
            let comment = LineComment {
                sha: text(args, "sha")?.into(),
                path: text(args, "path")?.into(),
                start: number(args, "start")?,
                end: number(args, "end")?,
                old: args["old"].as_bool().unwrap_or(false),
                body: text(args, "body")?.into(),
            };
            done(fetch::review_comment(gh, cwd, repo()?, item()?, &comment))
        }
        "set_field" => {
            let id = number(args, "field")?;
            let value = match &args["value"] {
                Value::String(value) => value.clone(),
                Value::Number(value) => value.to_string(),
                _ => return Err(Failure::bad("missing argument value")),
            };
            // The field's type decides how its value is written, so it is read first.
            let fields = fetch::org_fields(gh, cwd, owner()?)?;
            let field = fields.iter().find(|field| field.id == id).ok_or_else(|| {
                Failure::bad(format!("no field {id} in {}", owner().unwrap_or("")))
            })?;
            done(fetch::set_field(gh, cwd, repo()?, item()?, field, &value))
        }
        other => Err(Failure::bad(format!("unknown command {other}"))),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::fixtures::*;
    use std::sync::Mutex;

    /// Answers like the recorded acme/site (and a few more), takes the writes with their input,
    /// and fails the test on a run that may write or a write the allowlist does not know.
    #[derive(Default)]
    struct Recorded {
        writes: Mutex<Vec<(String, Option<String>)>>,
    }

    const ORG_FIELDS: &str = r#"[
        {"id": 5, "name": "Estimate", "data_type": "number"},
        {"id": 6, "name": "Area", "data_type": "single_select", "options": [{"name": "UI"}]}
    ]"#;

    impl Gh for Recorded {
        fn run(&self, _cwd: &Path, args: &[String]) -> Result<String, GhError> {
            assert!(crate::gh::is_read_only(args), "{args:?}");
            let line = args.join(" ");
            let reply = [
                ("repo view", REPO),
                ("issue list", ISSUES),
                ("pr list", PRS),
                ("issue view 12", ISSUE_12),
                ("pr view 31", PR_31),
                ("pulls/31/comments", PR_31_COMMENTS),
                ("pr diff 31", DIFF_31),
                ("orgs/acme/issue-fields", ORG_FIELDS),
                ("api user", r#"{"login":"me"}"#),
                ("issues/12/reactions", "[]"),
                ("run view --job 7001", JOB_7001_FAILED),
                ("contents/src/header.css", HEADER_CSS_AT_HEAD),
            ]
            .into_iter()
            .find(|(key, _)| line.contains(key));
            reply
                .map(|(_, text)| text.to_string())
                .ok_or(GhError::NotRepo)
        }

        fn write(
            &self,
            _cwd: &Path,
            args: &[String],
            input: Option<&str>,
        ) -> Result<String, GhError> {
            assert!(crate::gh::is_allowed_write(args), "{args:?}");
            self.writes
                .lock()
                .unwrap()
                .push((args.join(" "), input.map(String::from)));
            Ok(String::new())
        }
    }

    impl Recorded {
        fn call(&self, command: &str, args: Value) -> Reply {
            run(self, Path::new("/w"), command, &args)
        }

        /// The writes so far, taking them.
        fn written(&self) -> Vec<(String, Option<String>)> {
            std::mem::take(&mut *self.writes.lock().unwrap())
        }
    }

    struct FailsWith(GhError);

    impl Gh for FailsWith {
        fn run(&self, _cwd: &Path, _args: &[String]) -> Result<String, GhError> {
            Err(self.0.clone())
        }
    }

    #[test]
    fn reads_come_as_camel_case_json() {
        let gh = Recorded::default();
        assert_eq!(gh.call("repo", json!({})).unwrap(), json!("acme/site"));
        let at = json!({ "repo": "acme/site", "all": false, "query": "" });
        let issues = gh.call("issues", at.clone()).unwrap();
        assert_eq!(issues[0]["number"], 12);
        assert_eq!(issues[0]["state"], "open");
        assert!(issues[0]["updatedMs"].as_i64().unwrap() > 0);
        assert_eq!(gh.call("prs", at).unwrap()[1]["state"], "draft");

        let at = json!({ "repo": "acme/site", "number": 31 });
        let pr = gh.call("pr", at.clone()).unwrap();
        assert_eq!(pr["head"], "fix-header");
        assert_eq!(pr["reviewComments"].as_array().unwrap().len(), 3);
        assert_eq!(gh.call("pr_diff", at).unwrap(), json!(DIFF_31));
        let issue = gh
            .call("issue", json!({ "repo": "acme/site", "number": 12 }))
            .unwrap();
        assert_eq!(issue["number"], 12);
    }

    #[test]
    fn reads_of_a_file_a_log_and_an_organization() {
        let gh = Recorded::default();
        let file = gh
            .call(
                "file_at",
                json!({ "repo": "acme/site", "ref": "abc", "path": "src/header.css" }),
            )
            .unwrap();
        assert!(file.as_str().unwrap().contains("position: sticky"));
        let log = gh
            .call(
                "job_log",
                json!({ "repo": "acme/site", "job": 7001, "failed": true }),
            )
            .unwrap();
        assert_eq!(log, json!(JOB_7001_FAILED));
        let fields = gh.call("org_fields", json!({ "owner": "acme" })).unwrap();
        assert_eq!(fields[1]["dataType"], "single_select");
        assert_eq!(fields[1]["options"], json!(["UI"]));
    }

    #[test]
    fn a_failure_carries_a_kind_the_client_can_explain() {
        let at = json!({ "repo": "acme/site" });
        for (error, kind) in [
            (GhError::NotAuth, "NotAuth"),
            (GhError::Missing, "GhMissing"),
            (GhError::NotRepo, "NotRepo"),
            (GhError::Other("boom".into()), "GhFailed"),
        ] {
            let failure = run(&FailsWith(error), Path::new("/w"), "labels", &at).unwrap_err();
            assert_eq!(failure.kind, kind);
        }
        let boom = run(
            &FailsWith(GhError::Other("boom".into())),
            Path::new("/w"),
            "repo",
            &json!({}),
        );
        assert_eq!(envelope(boom)["error"]["message"], "boom");
    }

    #[test]
    fn missing_or_wrong_arguments_are_bad_args_and_run_nothing() {
        let gh = Recorded::default();
        for (command, args) in [
            ("issue", json!({ "repo": "acme/site" })),
            ("issue", json!({ "number": 12 })),
            (
                "comment",
                json!({ "repo": "r/r", "kind": "task", "number": 1, "body": "x" }),
            ),
            (
                "comment",
                json!({ "repo": "r/r", "kind": "pr", "number": 1, "body": "  " }),
            ),
            (
                "close",
                json!({ "repo": "r/r", "kind": "issue", "number": 1, "reason": "duplicate" }),
            ),
            (
                "edit",
                json!({ "repo": "r/r", "kind": "issue", "number": 1 }),
            ),
            (
                "edit",
                json!({ "repo": "r/r", "kind": "issue", "number": 1, "addLabels": "bug" }),
            ),
            (
                "set_field",
                json!({ "repo": "r/r", "number": 1, "owner": "acme", "field": 99, "value": "x" }),
            ),
            ("nonsense", json!({})),
        ] {
            let failure = gh.call(command, args).unwrap_err();
            assert_eq!(failure.kind, "BadArgs", "{command}: {}", failure.message);
        }
        assert!(gh.written().is_empty());
    }

    #[test]
    fn comments_closes_and_reopens_write_what_gh_expects() {
        let gh = Recorded::default();
        let at = json!({ "repo": "acme/site", "kind": "issue", "number": 12 });
        let with = |extra: Value| {
            let mut args = at.clone();
            args.as_object_mut()
                .unwrap()
                .extend(extra.as_object().unwrap().clone());
            args
        };
        assert_eq!(
            gh.call("comment", with(json!({ "body": "Looks good" })))
                .unwrap(),
            Value::Null
        );
        gh.call("close", with(json!({ "reason": "not planned" })))
            .unwrap();
        gh.call(
            "close",
            with(json!({ "reason": "duplicate", "duplicateOf": 9 })),
        )
        .unwrap();
        gh.call("close", at.clone()).unwrap();
        gh.call("reopen", at).unwrap();
        gh.call(
            "close",
            json!({ "repo": "acme/site", "kind": "pr", "number": 31 }),
        )
        .unwrap();
        let writes = gh.written();
        assert_eq!(writes[0].0, "issue comment 12 -R acme/site --body-file -");
        assert_eq!(writes[0].1.as_deref(), Some("Looks good"));
        assert_eq!(
            writes[1].0,
            "issue close 12 -R acme/site --reason not planned"
        );
        assert_eq!(
            writes[2].0,
            "issue close 12 -R acme/site --reason duplicate --duplicate-of 9"
        );
        assert_eq!(
            writes[3].0,
            "issue close 12 -R acme/site --reason completed"
        );
        assert_eq!(writes[4].0, "issue reopen 12 -R acme/site");
        assert_eq!(writes[5].0, "pr close 31 -R acme/site");
    }

    #[test]
    fn a_reaction_is_given_and_says_so() {
        let gh = Recorded::default();
        let on_item = json!({ "repo": "acme/site", "number": 12, "content": "heart" });
        assert_eq!(gh.call("react", on_item).unwrap(), json!(true));
        let writes = gh.written();
        assert_eq!(
            writes[0].0,
            "api -X POST repos/acme/site/issues/12/reactions -f content=heart"
        );
    }

    #[test]
    fn an_edit_names_each_change_and_clears_with_null() {
        let gh = Recorded::default();
        gh.call(
            "edit",
            json!({
                "repo": "acme/site", "kind": "issue", "number": 12,
                "title": "Header jumps", "addLabels": ["bug", "ui"], "removeAssignees": ["bob"],
                "milestone": null, "issueType": "Bug", "addProjects": ["Roadmap"],
            }),
        )
        .unwrap();
        gh.call(
            "edit",
            json!({ "repo": "acme/site", "kind": "pr", "number": 31, "milestone": "v2" }),
        )
        .unwrap();
        let writes = gh.written();
        let line = &writes[0].0;
        for part in [
            "issue edit 12 -R acme/site",
            "--add-label bug --add-label ui",
            "--remove-assignee bob",
            "--add-project Roadmap",
            "--title Header jumps",
            "--remove-milestone",
            "--type Bug",
        ] {
            assert!(line.contains(part), "{part} in {line}");
        }
        assert_eq!(writes[1].0, "pr edit 31 -R acme/site --milestone v2");
    }

    #[test]
    fn bodies_and_comments_are_replaced_through_stdin() {
        let gh = Recorded::default();
        gh.call(
            "edit_body",
            json!({ "repo": "acme/site", "kind": "pr", "number": 31, "body": "New text" }),
        )
        .unwrap();
        gh.call(
            "edit_comment",
            json!({ "repo": "acme/site", "id": 555, "body": "Fixed typo" }),
        )
        .unwrap();
        let writes = gh.written();
        assert_eq!(writes[0].0, "pr edit 31 -R acme/site --body-file -");
        assert_eq!(writes[0].1.as_deref(), Some("New text"));
        assert_eq!(
            writes[1].0,
            "api -X PATCH repos/acme/site/issues/comments/555 --input -"
        );
        let body: Value = serde_json::from_str(writes[1].1.as_deref().unwrap()).unwrap();
        assert_eq!(body, json!({ "body": "Fixed typo" }));
    }

    #[test]
    fn a_review_comment_covers_its_lines_on_the_side_asked() {
        let gh = Recorded::default();
        gh.call(
            "review_comment",
            json!({
                "repo": "acme/site", "number": 31, "sha": "abc123", "path": "src/header.css",
                "start": 2, "end": 4, "old": true, "body": "Why fixed?",
            }),
        )
        .unwrap();
        let writes = gh.written();
        assert_eq!(
            writes[0].0,
            "api -X POST repos/acme/site/pulls/31/comments --input -"
        );
        let body: Value = serde_json::from_str(writes[0].1.as_deref().unwrap()).unwrap();
        assert_eq!(body["commit_id"], "abc123");
        assert_eq!(body["side"], "LEFT");
        assert_eq!(
            (body["start_line"].as_u64(), body["line"].as_u64()),
            (Some(2), Some(4))
        );
    }

    #[test]
    fn a_field_is_set_by_its_id_in_the_way_its_type_wants() {
        let gh = Recorded::default();
        let at = json!({ "repo": "acme/site", "number": 12, "owner": "acme" });
        let set = |field: u64, value: Value| {
            let mut args = at.clone();
            args["field"] = field.into();
            args["value"] = value;
            gh.call("set_field", args).unwrap();
        };
        set(5, json!("3"));
        set(6, json!("UI"));
        let writes = gh.written();
        assert_eq!(
            writes[0].0,
            "api -X POST repos/acme/site/issues/12/issue-field-values --input -"
        );
        let body =
            |i: usize| -> Value { serde_json::from_str(writes[i].1.as_deref().unwrap()).unwrap() };
        assert_eq!(
            body(0)["issue_field_values"][0],
            json!({ "field_id": 5, "value": 3.0 })
        );
        assert_eq!(
            body(1)["issue_field_values"][0],
            json!({ "field_id": 6, "value": "UI" })
        );
    }

    #[test]
    fn the_envelope_is_ok_or_an_error() {
        assert_eq!(envelope(Ok(json!([1]))), json!({ "ok": [1] }));
        assert_eq!(
            envelope(Err(Failure::bad("no"))),
            json!({ "error": { "kind": "BadArgs", "message": "no" } })
        );
    }
}

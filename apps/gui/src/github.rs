//! The GitHub view's data: issues and pull requests of the session's repository, read through
//! `neo-github`, and the few writes a button in the view asks for (a comment, closing and
//! reopening, a reaction), which go through its allowlist as the terminal app's do. The
//! commands are the crate's (`neo_github::commands`, the ones the daemon serves to the phone);
//! each `gh_*` command here is one of them with the session's `cwd` among its arguments.

use std::path::Path;

use neo_github::commands::{self, Failure};
use neo_github::fetch;
use neo_github::format;
use neo_github::gh::{Gh, GhCli};
use neo_github::model::Kind;
use serde_json::{Value, json};
use svelte_gpui::{CommandError, Commands};

/// A failure for the UI: the code says what the user can do about it.
fn failure(error: Failure) -> CommandError {
    CommandError::with_code(error.kind, error.message)
}

/// Runs the crate's `command` in the `cwd` the view passes along with its arguments.
pub fn call(gh: &dyn Gh, command: &str, args: &Value) -> Result<Value, CommandError> {
    let cwd = args["cwd"]
        .as_str()
        .ok_or_else(|| CommandError::new("missing argument cwd"))?;
    commands::run(gh, Path::new(cwd), command, args).map_err(failure)
}

/// What "send to the model" puts into the session: a line of instruction, then the issue or
/// pull request with its conversation, trimmed to a bounded size.
pub fn send_text(gh: &dyn Gh, kind: Kind, args: &Value) -> Result<Value, CommandError> {
    let cwd = args["cwd"]
        .as_str()
        .ok_or_else(|| CommandError::new("missing argument cwd"))?;
    let (repo, number) = (args["repo"].as_str(), args["number"].as_u64());
    let (Some(repo), Some(number)) = (repo, number) else {
        return Err(CommandError::new("missing argument repo or number"));
    };
    let detail = fetch::detail(gh, Path::new(cwd), kind, repo, number)
        .map_err(|error| failure(error.into()))?;
    Ok(json!(format::send_text(repo, &detail)))
}

/// The commands, on the real `gh`.
pub fn register(commands: Commands) -> Commands {
    commands
        .command("gh_repo", |args| call(&GhCli, "repo", &args))
        .command("gh_issues", |args| call(&GhCli, "issues", &args))
        .command("gh_prs", |args| call(&GhCli, "prs", &args))
        .command("gh_issue", |args| call(&GhCli, "issue", &args))
        .command("gh_pr", |args| call(&GhCli, "pr", &args))
        .command("gh_pr_diff", |args| call(&GhCli, "pr_diff", &args))
        .command("gh_issue_text", |args| {
            send_text(&GhCli, Kind::Issue, &args)
        })
        .command("gh_pr_text", |args| send_text(&GhCli, Kind::Pr, &args))
        .command("gh_labels", |args| call(&GhCli, "labels", &args))
        .command("gh_comment", |args| call(&GhCli, "comment", &args))
        .command("gh_close", |args| call(&GhCli, "close", &args))
        .command("gh_reopen", |args| call(&GhCli, "reopen", &args))
        .command("gh_react", |args| call(&GhCli, "react", &args))
}

#[cfg(test)]
mod tests {
    use super::*;
    use neo_github::fixtures::*;
    use neo_github::gh::GhError;

    /// Answers like the recorded acme/site, and fails the test on a command that may write.
    struct Recorded;

    impl Gh for Recorded {
        fn run(&self, _cwd: &Path, args: &[String]) -> Result<String, GhError> {
            assert!(neo_github::gh::is_read_only(args), "{args:?}");
            let line = args.join(" ");
            let reply = [
                ("repo view", REPO),
                ("issue list", ISSUES),
                ("pr list", PRS),
                ("issue view 12", ISSUE_12),
                ("pr view 31", PR_31),
                ("pulls/31/comments", PR_31_COMMENTS),
                ("pr diff 31", DIFF_31),
            ]
            .into_iter()
            .find(|(key, _)| line.contains(key));
            reply
                .map(|(_, text)| text.to_string())
                .ok_or(GhError::NotRepo)
        }
    }

    #[test]
    fn lists_and_details_come_as_camel_case_json() {
        let args = json!({ "cwd": "/w", "repo": "acme/site", "all": false, "query": "" });
        assert_eq!(call(&Recorded, "repo", &args).unwrap(), json!("acme/site"));
        let issues = call(&Recorded, "issues", &args).unwrap();
        assert_eq!(issues[0]["number"], 12);
        assert_eq!(issues[0]["state"], "open");
        assert!(issues[0]["updatedMs"].as_i64().unwrap() > 0);
        let prs = call(&Recorded, "prs", &args).unwrap();
        assert_eq!(prs[1]["state"], "draft");

        let args = json!({ "cwd": "/w", "repo": "acme/site", "number": 31 });
        let pr = call(&Recorded, "pr", &args).unwrap();
        assert_eq!(pr["head"], "fix-header");
        // The recorded PR has three line comments, one a reply (crates/github's tests).
        assert_eq!(pr["reviewComments"].as_array().unwrap().len(), 3);
        assert_eq!(call(&Recorded, "pr_diff", &args).unwrap(), json!(DIFF_31));
        let sent = send_text(&Recorded, Kind::Pr, &args).unwrap();
        assert!(
            sent.as_str()
                .unwrap()
                .contains("<github-pr repo=\"acme/site\"")
        );
    }

    #[test]
    fn a_failure_carries_a_code_the_view_can_explain() {
        let args = json!({ "cwd": "/w" });
        let error = call(&FailsWith(GhError::NotAuth), "repo", &args).unwrap_err();
        assert_eq!(error.code.as_deref(), Some("NotAuth"));
        let error = call(&FailsWith(GhError::Missing), "repo", &args).unwrap_err();
        assert_eq!(error.code.as_deref(), Some("GhMissing"));
        let error = call(&Recorded, "repo", &json!({})).unwrap_err();
        assert!(error.message.contains("cwd"));
    }

    struct FailsWith(GhError);

    impl Gh for FailsWith {
        fn run(&self, _cwd: &Path, _args: &[String]) -> Result<String, GhError> {
            Err(self.0.clone())
        }
    }

    /// Takes the writes it is given (each must be one the allowlist knows) and their input.
    #[derive(Default)]
    struct Writes(std::sync::Mutex<Vec<(String, Option<String>)>>);

    impl Gh for Writes {
        fn run(&self, _cwd: &Path, _args: &[String]) -> Result<String, GhError> {
            Err(GhError::NotRepo)
        }
        fn write(
            &self,
            _cwd: &Path,
            args: &[String],
            input: Option<&str>,
        ) -> Result<String, GhError> {
            assert!(neo_github::gh::is_allowed_write(args), "{args:?}");
            self.0
                .lock()
                .unwrap()
                .push((args.join(" "), input.map(String::from)));
            Ok(String::new())
        }
    }

    #[test]
    fn the_view_s_buttons_write_through_the_allowlist() {
        let gh = Writes::default();
        let at = json!({ "cwd": "/w", "repo": "acme/site", "kind": "issue", "number": 12 });
        call(&gh, "comment", &json!({ "cwd": "/w", "repo": "acme/site", "kind": "issue", "number": 12, "body": "Looks good" })).unwrap();
        call(&gh, "close", &json!({ "cwd": "/w", "repo": "acme/site", "kind": "issue", "number": 12, "reason": "not planned" })).unwrap();
        call(&gh, "reopen", &at).unwrap();
        let writes = gh.0.lock().unwrap();
        assert_eq!(writes[0].1.as_deref(), Some("Looks good"));
        assert!(writes[1].0.contains("close 12") && writes[1].0.contains("not planned"));
        assert!(writes[2].0.contains("reopen 12"));
        // An empty comment is never sent.
        drop(writes);
        let empty =
            json!({ "cwd": "/w", "repo": "acme/site", "kind": "pr", "number": 31, "body": "  " });
        assert!(call(&gh, "comment", &empty).is_err());
        assert_eq!(gh.0.lock().unwrap().len(), 3);
    }

    #[test]
    fn the_real_runner_cannot_write() {
        // The commands never build a write, and the runner refuses one that someone adds.
        let args = ["issue", "comment", "1", "--body", "x"].map(String::from);
        assert!(GhCli.run(Path::new("."), &args).is_err());
    }
}

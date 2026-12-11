//! The questions about the agent's edits that wait for the user, answerable from nvim.
//!
//! What waits, by the session's approvals mode (see daemon/src/permissions.ts and review.ts):
//! - `ask`: a `permission_request` with the edit's diff and nothing written yet. Options `allow`,
//!   `always` (for the session) and `reject`.
//! - `review`: the edit is written, a `permission_request` with the diff offers `keep` or
//!   `revert`.
//! - `edits`: the turn's edits are written, a `choice` with a diff per file offers `keep`,
//!   `revert` (all of it), a revert per file and `changes`.
//!
//! Questions that aren't about an edit (a command to run, a secret file) stay for term's card.
//! An answer is `neo.permit` or `neo.choose` with `{id, option}`, the same as a press of a card's
//! button, so the card resolves in every client when nvim answers.
//!
//! to nvim: `{"type":"approval","id","session","agent","title","written","always","edits":
//! [{"path","old","new"}]}` when one starts to wait, `{"type":"approval_done","id","option",
//! "allowed"}` when it was answered (by anyone) or dropped.

use std::collections::{HashMap, HashSet};

use neo_sdk::protocol::{
    ChoiceOption, DiffContent, PermissionOption, PermissionOptionKind, SessionEvent,
    ToolCallContent,
};
use serde_json::{Value, json};

use crate::follow;

/// What a question is answered with.
struct Question {
    session: String,
    choice: bool,
    agent: String,
    title: String,
    /// The edit is on disk already: the question is to keep it or put it back.
    written: bool,
    allow: String,
    always: Option<String>,
    deny: String,
    edits: Vec<DiffContent>,
    /// Nvim was told it waits.
    told: bool,
}

impl Question {
    fn open(&self, id: &str, cwd: &str) -> Value {
        let edits: Vec<Value> = self
            .edits
            .iter()
            .map(|d| {
                json!({
                    "path": follow::absolute(&d.path, cwd),
                    "old": d.old_text,
                    "new": d.new_text,
                })
            })
            .collect();
        json!({
            "type": "approval", "id": id, "session": self.session, "agent": self.agent,
            "title": self.title, "written": self.written, "always": self.always.is_some(),
            "edits": edits,
        })
    }
}

/// The id of the option of `kind`, `once` ones before the rest.
fn of_kind(options: &[PermissionOption], kinds: [PermissionOptionKind; 2]) -> Option<String> {
    kinds
        .iter()
        .find_map(|kind| options.iter().find(|o| o.kind == *kind))
        .map(|o| o.id.clone())
}

fn diffs(content: &[ToolCallContent]) -> Vec<DiffContent> {
    content
        .iter()
        .filter_map(|c| match c {
            ToolCallContent::DiffContent(d) => Some(d.clone()),
            _ => None,
        })
        .collect()
}

/// How to answer once the user decided.
#[derive(Debug, PartialEq)]
pub struct Answer {
    pub session: String,
    /// The item of the card, which the daemon doesn't need to find the question.
    pub item: String,
    pub action: &'static str,
    pub args: Value,
}

#[derive(Default)]
pub struct Approvals {
    open: HashMap<String, Question>,
    /// Sessions whose replay is over: from then on a question that starts to wait is told.
    live: HashSet<String>,
}

impl Approvals {
    /// What `event` of `session` (whose folder is `cwd`) means for nvim.
    pub fn event(&mut self, session: &str, event: &SessionEvent, cwd: &str) -> Vec<Value> {
        let live = self.live.contains(session);
        match event {
            SessionEvent::PermissionRequest(r) => {
                let edits = diffs(r.content.as_deref().unwrap_or_default());
                let allow = of_kind(
                    &r.options,
                    [
                        PermissionOptionKind::AllowOnce,
                        PermissionOptionKind::AllowAlways,
                    ],
                );
                let deny = of_kind(
                    &r.options,
                    [
                        PermissionOptionKind::RejectOnce,
                        PermissionOptionKind::RejectAlways,
                    ],
                );
                let (Some(allow), Some(deny)) = (allow, deny) else {
                    return vec![];
                };
                if edits.is_empty() {
                    return vec![];
                }
                let always = r
                    .options
                    .iter()
                    .find(|o| o.kind == PermissionOptionKind::AllowAlways && o.id != allow)
                    .map(|o| o.id.clone());
                let question = Question {
                    session: session.to_string(),
                    choice: false,
                    agent: r.agent.clone(),
                    title: r.title.clone(),
                    written: r.options.iter().any(|o| o.id == "keep"),
                    allow,
                    always,
                    deny,
                    edits,
                    told: false,
                };
                self.add(&r.id, question, live, cwd)
            }
            SessionEvent::Choice(c) => {
                let edits = c.edits.clone().unwrap_or_default();
                let has = |id: &str| c.options.iter().any(|o: &ChoiceOption| o.id == id);
                if edits.is_empty() || !has("keep") || !has("revert") {
                    return vec![];
                }
                let question = Question {
                    session: session.to_string(),
                    choice: true,
                    agent: "agent".into(),
                    title: c.title.clone(),
                    written: true,
                    allow: "keep".into(),
                    always: None,
                    deny: "revert".into(),
                    edits,
                    told: false,
                };
                self.add(&c.id, question, live, cwd)
            }
            SessionEvent::PermissionResolved(r) => self.done(&r.id, r.option.as_deref()),
            SessionEvent::ChoiceMade(c) => self.done(&c.id, c.option.as_deref()),
            _ => vec![],
        }
    }

    fn add(&mut self, id: &str, mut question: Question, live: bool, cwd: &str) -> Vec<Value> {
        let mut told = vec![];
        if live {
            question.told = true;
            told.push(question.open(id, cwd));
        }
        self.open.insert(id.to_string(), question);
        told
    }

    fn done(&mut self, id: &str, option: Option<&str>) -> Vec<Value> {
        let Some(q) = self.open.remove(id) else {
            return vec![];
        };
        if !q.told {
            return vec![];
        }
        let allowed = option.is_some_and(|o| o == q.allow || q.always.as_deref() == Some(o));
        vec![json!({"type": "approval_done", "id": id, "option": option, "allowed": allowed})]
    }

    /// The replay of `session` is over: the questions still open in it start to wait. Those
    /// nvim knows already (after a reconnect) aren't told again.
    pub fn live(&mut self, session: &str, cwd: &str) -> Vec<Value> {
        self.live.insert(session.to_string());
        let mut told = vec![];
        let mut ids: Vec<&String> = self
            .open
            .iter()
            .filter(|(_, q)| q.session == session && !q.told)
            .map(|(id, _)| id)
            .collect();
        ids.sort();
        let ids: Vec<String> = ids.into_iter().cloned().collect();
        for id in ids {
            if let Some(q) = self.open.get_mut(&id) {
                q.told = true;
                told.push(q.open(&id, cwd));
            }
        }
        told
    }

    /// `session` isn't watched any more: its questions aren't nvim's to answer.
    pub fn forget(&mut self, session: &str) -> Vec<Value> {
        self.live.remove(session);
        let ids: Vec<String> = self
            .open
            .iter()
            .filter(|(_, q)| q.session == session)
            .map(|(id, _)| id.clone())
            .collect();
        ids.iter()
            .flat_map(|id| self.done(id, None))
            .collect::<Vec<_>>()
    }

    /// The daemon call that answers question `id`: allow (`always`: for the session, where the
    /// question has that) or deny.
    pub fn answer(&self, id: &str, allow: bool, always: bool) -> Result<Answer, String> {
        let q = self
            .open
            .get(id)
            .ok_or("that question was answered already")?;
        let option = match (allow, always, &q.always) {
            (true, true, Some(always)) => always,
            (true, _, _) => &q.allow,
            (false, _, _) => &q.deny,
        };
        let (item, action) = if q.choice {
            (format!("q-{id}"), "neo.choose")
        } else {
            (format!("p-{id}"), "neo.permit")
        };
        Ok(Answer {
            session: q.session.clone(),
            item,
            action,
            args: json!({"id": id, "option": option}),
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn event(v: Value) -> SessionEvent {
        serde_json::from_value(v).unwrap()
    }

    fn edit_request(id: &str, options: Value) -> SessionEvent {
        event(json!({
            "type": "permission_request", "id": id, "agent": "agent", "title": "edit a.ts",
            "toolCallId": "t1", "kind": "edit", "options": options,
            "content": [{"type": "diff", "path": "a.ts", "oldText": "a\n", "newText": "b\n"}]
        }))
    }

    fn ask_options() -> Value {
        json!([
            {"id": "allow", "name": "Allow", "kind": "allow_once"},
            {"id": "always", "name": "Allow for this session", "kind": "allow_always"},
            {"id": "reject", "name": "Reject", "kind": "reject_once"}
        ])
    }

    fn review_options() -> Value {
        json!([
            {"id": "keep", "name": "Keep", "kind": "allow_once"},
            {"id": "revert", "name": "Revert", "kind": "reject_once"}
        ])
    }

    /// Approvals with `site` replayed and live.
    fn live() -> Approvals {
        let mut a = Approvals::default();
        a.live("site", "/w");
        a
    }

    #[test]
    fn an_edit_waiting_to_be_written_is_told_with_its_diff_and_answered_by_its_options() {
        let mut a = live();
        let told = a.event("site", &edit_request("p_1", ask_options()), "/w");
        assert_eq!(told.len(), 1);
        let msg = &told[0];
        assert_eq!(msg["type"], "approval");
        assert_eq!(msg["written"], false);
        assert_eq!(msg["always"], true);
        assert_eq!(msg["edits"][0]["path"], "/w/a.ts");
        assert_eq!(msg["edits"][0]["old"], "a\n");
        assert_eq!(msg["edits"][0]["new"], "b\n");

        let pick = |allow, always| a.answer("p_1", allow, always).unwrap();
        let allowed = pick(true, false);
        assert_eq!(allowed.action, "neo.permit");
        assert_eq!(allowed.session, "site");
        assert_eq!(allowed.args, json!({"id": "p_1", "option": "allow"}));
        assert_eq!(pick(true, true).args["option"], "always");
        assert_eq!(pick(false, false).args["option"], "reject");
        // Whoever answers, nvim hears it, and what it was.
        let done = a.event(
            "site",
            &event(json!({"type": "permission_resolved", "id": "p_1", "option": "always"})),
            "/w",
        );
        assert_eq!(done[0]["type"], "approval_done");
        assert_eq!(done[0]["allowed"], true);
        assert!(a.answer("p_1", true, false).is_err());
    }

    #[test]
    fn a_written_edit_is_kept_or_reverted() {
        let mut a = live();
        let told = a.event("site", &edit_request("p_2", review_options()), "/w");
        assert_eq!(told[0]["written"], true);
        assert_eq!(told[0]["always"], false);
        assert_eq!(a.answer("p_2", true, true).unwrap().args["option"], "keep");
        assert_eq!(
            a.answer("p_2", false, false).unwrap().args["option"],
            "revert"
        );
        let done = a.event(
            "site",
            &event(json!({"type": "permission_resolved", "id": "p_2", "option": "revert"})),
            "/w",
        );
        assert_eq!(done[0]["allowed"], false);
    }

    #[test]
    fn a_turns_review_is_a_choice_answered_with_neo_choose() {
        let mut a = live();
        let choice = event(json!({
            "type": "choice", "id": "c_1", "title": "Edited 2 files: a.ts, b.ts",
            "options": [
                {"id": "keep", "name": "Keep"}, {"id": "revert", "name": "Revert all"},
                {"id": "revert:/w/a.ts", "name": "Revert a.ts"}, {"id": "changes", "name": "Request changes"}
            ],
            "edits": [
                {"type": "diff", "path": "/w/a.ts", "oldText": "a\n", "newText": "b\n"},
                {"type": "diff", "path": "/w/b.ts", "newText": "new\n"}
            ]
        }));
        let told = a.event("site", &choice, "/w");
        assert_eq!(told[0]["written"], true);
        assert_eq!(told[0]["edits"].as_array().unwrap().len(), 2);
        assert_eq!(told[0]["edits"][1]["old"], Value::Null);
        let keep = a.answer("c_1", true, false).unwrap();
        assert_eq!(keep.action, "neo.choose");
        assert_eq!(keep.args, json!({"id": "c_1", "option": "keep"}));
        assert_eq!(
            a.answer("c_1", false, false).unwrap().args["option"],
            "revert"
        );
        let made = event(json!({"type": "choice_made", "id": "c_1", "option": "keep"}));
        assert_eq!(a.event("site", &made, "/w")[0]["allowed"], true);
    }

    #[test]
    fn questions_that_are_not_about_an_edit_are_left_to_term() {
        let mut a = live();
        let run = event(json!({
            "type": "permission_request", "id": "p_3", "agent": "agent", "title": "Run this command?",
            "kind": "execute", "options": ask_options(),
            "content": [{"type": "text", "text": "ls"}]
        }));
        assert!(a.event("site", &run, "/w").is_empty());
        let model = event(json!({
            "type": "choice", "id": "c_2", "title": "Model",
            "options": [{"id": "keep", "name": "x"}, {"id": "revert", "name": "y"}]
        }));
        assert!(a.event("site", &model, "/w").is_empty());
        assert!(a.answer("p_3", true, false).is_err());
    }

    #[test]
    fn a_replay_tells_only_what_still_waits_and_only_once() {
        let mut a = Approvals::default();
        // Replaying: one answered long ago, one still open. Nothing is told yet.
        assert!(
            a.event("site", &edit_request("old", ask_options()), "/w")
                .is_empty()
        );
        let old = event(json!({"type": "permission_resolved", "id": "old", "option": "allow"}));
        assert!(a.event("site", &old, "/w").is_empty());
        assert!(
            a.event("site", &edit_request("open", ask_options()), "/w")
                .is_empty()
        );
        let told = a.live("site", "/w");
        assert_eq!(told.len(), 1);
        assert_eq!(told[0]["id"], "open");
        // A reconnect replays nothing new, and doesn't tell it again.
        assert!(a.live("site", "/w").is_empty());
    }

    #[test]
    fn leaving_a_session_drops_its_questions() {
        let mut a = live();
        a.event("site", &edit_request("p_4", ask_options()), "/w");
        let dropped = a.forget("site");
        assert_eq!(dropped[0]["type"], "approval_done");
        assert_eq!(dropped[0]["id"], "p_4");
        assert_eq!(dropped[0]["allowed"], false);
        assert!(a.answer("p_4", true, false).is_err());
    }
}

//! The state of the session nvim works with, for nvim's statusline.
//!
//! The daemon tells every client when a session changes (`session.changed`). This keeps the
//! sessions from those and the one nvim works with, resolved when sessions come and go, the
//! user pins one, the agent moves or the file in front of nvim changes, and not at every event.
//! Each call returns the message for nvim when what the statusline shows changed:
//! `{"type":"status","session","title","state","asking","queued"}`, or no `session` when none
//! works in nvim's folder.

use std::sync::{Mutex, MutexGuard};

use neo_sdk::protocol::{AgentFocus, SessionInfo};
use serde_json::{Value, json};

use crate::sessions;

/// What the statusline shows of a session.
#[derive(Debug, Clone, PartialEq)]
struct Line {
    session: String,
    title: Option<String>,
    state: &'static str,
    asking: i64,
    queued: i64,
}

impl Line {
    fn of(session: &SessionInfo) -> Line {
        Line {
            session: session.id.clone(),
            title: session.title.clone(),
            state: sessions::kind(session),
            asking: session.asking.unwrap_or(0),
            queued: session.queued,
        }
    }
}

fn message(line: Option<&Line>) -> Value {
    match line {
        Some(l) => json!({
            "type": "status", "session": l.session, "title": l.title, "state": l.state,
            "asking": l.asking, "queued": l.queued,
        }),
        None => json!({"type": "status", "session": null}),
    }
}

#[derive(Default)]
struct State {
    sessions: Vec<SessionInfo>,
    pinned: Option<String>,
    focus: Option<String>,
    focus_app: Option<String>,
    /// The file in front of nvim, whose folder's session it works with (nvim's cwd before one).
    from: String,
    /// The session nvim works with, out of `sessions`.
    resolved: Option<String>,
    /// What nvim was last told.
    sent: Option<Line>,
}

impl State {
    fn resolve(&mut self) {
        self.resolved = sessions::pick(
            &self.sessions,
            self.pinned.as_deref(),
            self.focus.as_deref(),
            &self.from,
        )
        .map(|s| s.id.clone());
    }

    /// The message for nvim, if what it shows changed since it was last told.
    fn emit(&mut self) -> Option<Value> {
        let now = self
            .resolved
            .as_ref()
            .and_then(|id| self.sessions.iter().find(|s| &s.id == id))
            .map(Line::of);
        if now == self.sent {
            return None;
        }
        let msg = message(now.as_ref());
        self.sent = now;
        Some(msg)
    }

    fn resolve_and_emit(&mut self) -> Option<Value> {
        self.resolve();
        self.emit()
    }
}

pub struct Status(Mutex<State>);

impl Status {
    /// For an nvim whose cwd is `cwd`.
    pub fn new(cwd: &str) -> Status {
        Status(Mutex::new(State {
            from: cwd.to_string(),
            ..State::default()
        }))
    }

    fn state(&self) -> MutexGuard<'_, State> {
        self.0.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// All the sessions, as listed (at the start, and when nvim asks for them).
    pub fn reload(&self, list: Vec<SessionInfo>) -> Option<Value> {
        let mut s = self.state();
        s.sessions = list;
        s.resolve_and_emit()
    }

    /// `session.changed`. Only a session that wasn't known can change which one nvim works with.
    pub fn changed(&self, info: SessionInfo) -> Option<Value> {
        let mut s = self.state();
        let appeared = match s.sessions.iter_mut().find(|k| k.id == info.id) {
            Some(known) => {
                *known = info;
                false
            }
            None => {
                s.sessions.push(info);
                true
            }
        };
        if appeared {
            s.resolve();
        }
        s.emit()
    }

    /// `session.removed`.
    pub fn removed(&self, id: &str) -> Option<Value> {
        let mut s = self.state();
        s.sessions.retain(|k| k.id != id);
        if s.resolved.as_deref() == Some(id) {
            s.resolve();
        }
        s.emit()
    }

    /// `agent.focus`: among sessions in one folder, the agent's current one is the one.
    pub fn focus(&self, focus: &AgentFocus) -> Option<Value> {
        let mut s = self.state();
        s.focus = Some(focus.session.clone());
        s.focus_app = focus.app.clone();
        s.resolve_and_emit()
    }

    /// The user picked a session for this nvim (none: back to the folder's).
    pub fn pin(&self, session: Option<String>) -> Option<Value> {
        let mut s = self.state();
        s.pinned = session;
        s.resolve_and_emit()
    }

    /// The file in front of nvim changed. An empty name (an unnamed buffer) changes nothing.
    pub fn at(&self, file: &str) -> Option<Value> {
        let mut s = self.state();
        if file.is_empty() || s.from == file {
            return None;
        }
        s.from = file.to_string();
        s.resolve_and_emit()
    }

    /// The session nvim works with.
    pub fn current(&self) -> Option<String> {
        self.state().resolved.clone()
    }

    /// The session the user pinned.
    pub fn pinned(&self) -> Option<String> {
        self.state().pinned.clone()
    }

    /// The app the agent is in now.
    pub fn focus_app(&self) -> Option<String> {
        self.state().focus_app.clone()
    }

    /// The answer to `{"type":"sessions"}`, from the sessions as `list` has them.
    pub fn picker(&self, now_ms: i64) -> Value {
        let s = self.state();
        sessions::message(
            &s.sessions,
            s.pinned.as_deref(),
            s.focus.as_deref(),
            &s.from,
            now_ms,
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::sessions::info;

    fn running(mut s: SessionInfo) -> SessionInfo {
        s.state = neo_sdk::protocol::SessionState::Running;
        s
    }

    #[test]
    fn nvim_hears_when_what_it_shows_changes_and_not_otherwise() {
        let status = Status::new("/w/site");
        let site = info("site", "/w/site", 1);
        let first = status.reload(vec![site.clone(), info("blog", "/w/blog", 2)]);
        assert_eq!(first.unwrap()["state"], "idle");
        // Another session running, or this one active without a change in state: nothing.
        assert!(
            status
                .changed(running(info("blog", "/w/blog", 3)))
                .is_none()
        );
        let mut busy = site.clone();
        busy.last_activity = 9;
        assert!(status.changed(busy).is_none());
        // This one runs, then asks.
        let msg = status.changed(running(site.clone())).unwrap();
        assert_eq!(
            (msg["session"].as_str(), msg["state"].as_str()),
            (Some("site"), Some("running"))
        );
        let mut asking = running(site);
        asking.asking = Some(2);
        let msg = status.changed(asking).unwrap();
        assert_eq!(
            (msg["state"].as_str(), msg["asking"].as_i64()),
            (Some("asking"), Some(2))
        );
    }

    #[test]
    fn a_session_in_the_folder_appearing_or_vanishing_changes_the_session() {
        let status = Status::new("/w/site/src");
        // None works in the folder.
        assert!(status.reload(vec![info("blog", "/w/blog", 2)]).is_none());
        assert_eq!(status.current(), None);
        // One appears.
        let msg = status.changed(info("site", "/w/site", 3)).unwrap();
        assert_eq!(msg["session"], "site");
        assert_eq!(status.current().as_deref(), Some("site"));
        // It is removed: none again, and nvim is told.
        let msg = status.removed("site").unwrap();
        assert_eq!(msg["session"], Value::Null);
        assert_eq!(status.current(), None);
    }

    #[test]
    fn pinning_picks_the_session_and_unpinning_goes_back() {
        let status = Status::new("/w/site");
        status.reload(vec![info("site", "/w/site", 1), info("blog", "/w/blog", 2)]);
        let msg = status.pin(Some("blog".into())).unwrap();
        assert_eq!(msg["session"], "blog");
        assert_eq!(status.pinned().as_deref(), Some("blog"));
        // A pinned session that goes away leaves the folder's.
        let msg = status.removed("blog").unwrap();
        assert_eq!(msg["session"], "site");
        // Unpinning when the folder's session is shown already tells nvim nothing.
        assert!(status.pin(None).is_none());
    }

    #[test]
    fn another_file_can_be_another_folders_session() {
        let status = Status::new("/w/site");
        status.reload(vec![info("site", "/w/site", 1), info("blog", "/w/blog", 2)]);
        let msg = status.at("/w/blog/post.md").unwrap();
        assert_eq!(msg["session"], "blog");
        // An unnamed buffer, or the same file again, changes nothing.
        assert!(status.at("").is_none());
        assert!(status.at("/w/blog/post.md").is_none());
    }

    #[test]
    fn the_agents_session_decides_between_two_in_one_folder() {
        let status = Status::new("/w/site");
        status.reload(vec![info("a", "/w/site", 5), info("b", "/w/site", 1)]);
        assert_eq!(status.current().as_deref(), Some("a"));
        let focus: AgentFocus =
            serde_json::from_value(json!({"session": "b", "app": "terminal", "reason": "user"}))
                .unwrap();
        let msg = status.focus(&focus).unwrap();
        assert_eq!(msg["session"], "b");
        assert_eq!(status.focus_app().as_deref(), Some("terminal"));
    }
}

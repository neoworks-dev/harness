//! Which session nvim works with, and the list `:NeoSessions` picks from.

use neo_sdk::protocol::{SessionInfo, SessionState};
use serde_json::{Value, json};

/// Whether `session` works in a folder that holds `path`.
pub fn holds(session: &SessionInfo, path: &str) -> bool {
    let dir = session.cwd.trim_end_matches('/');
    path == dir || path.starts_with(&format!("{dir}/"))
}

/// The session nvim works with when the file in front of it is `from`: the one the user pinned
/// while it exists, else the one in the file's folder (see [`crate::session_for`]).
pub fn pick<'a>(
    sessions: &'a [SessionInfo],
    pinned: Option<&str>,
    focus: Option<&str>,
    from: &str,
) -> Option<&'a SessionInfo> {
    if let Some(pin) = pinned.and_then(|id| sessions.iter().find(|s| s.id == id)) {
        return Some(pin);
    }
    let id = crate::session_for(sessions, focus, from)?;
    sessions.iter().find(|s| s.id == id)
}

/// What the session is doing, for the statusline: `asking` when it waits for the user, `running`
/// while a turn runs (or the agent waits on background work), else `idle`.
pub fn kind(session: &SessionInfo) -> &'static str {
    if session.asking.unwrap_or(0) > 0 {
        "asking"
    } else if session.state == SessionState::Running
        || session.waiting_on.as_ref().is_some_and(|w| !w.is_empty())
    {
        "running"
    } else {
        "idle"
    }
}

/// The sessions in the order to pick from: those working in a folder that holds `from` first
/// (the innermost folder first), then the rest; each group by recent activity.
pub fn ordered<'a>(sessions: &'a [SessionInfo], from: &str) -> Vec<&'a SessionInfo> {
    let mut list: Vec<&SessionInfo> = sessions.iter().collect();
    list.sort_by_key(|s| {
        let depth = if holds(s, from) {
            s.cwd.trim_end_matches('/').len() as i64
        } else {
            -1
        };
        (std::cmp::Reverse(depth), std::cmp::Reverse(s.last_activity))
    });
    list
}

/// How long ago, short: `now`, `5m`, `3h`, `2d`.
pub fn ago(now_ms: i64, then_ms: i64) -> String {
    let secs = (now_ms - then_ms).max(0) / 1000;
    match secs {
        0..60 => "now".into(),
        60..3600 => format!("{}m", secs / 60),
        3600..86400 => format!("{}h", secs / 3600),
        _ => format!("{}d", secs / 86400),
    }
}

/// The answer to `{"type":"sessions"}`: the sessions in picking order, which of them is the one
/// nvim works with now, and which the user pinned.
pub fn message(
    sessions: &[SessionInfo],
    pinned: Option<&str>,
    focus: Option<&str>,
    from: &str,
    now_ms: i64,
) -> Value {
    let current = pick(sessions, pinned, focus, from).map(|s| s.id.as_str());
    let items: Vec<Value> = ordered(sessions, from)
        .into_iter()
        .map(|s| {
            json!({
                "id": s.id,
                "title": s.title,
                "cwd": s.cwd,
                "state": kind(s),
                "ago": ago(now_ms, s.last_activity),
                "here": holds(s, from),
            })
        })
        .collect();
    json!({"type": "sessions", "sessions": items, "current": current, "pinned": pinned})
}

#[cfg(test)]
pub fn info(id: &str, cwd: &str, last: i64) -> SessionInfo {
    serde_json::from_value(json!({
        "id": id, "cwd": cwd, "createdAt": 0, "lastActivity": last, "lastSeq": 0,
        "state": "idle", "queued": 0
    }))
    .unwrap()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ids(list: &[&SessionInfo]) -> Vec<String> {
        list.iter().map(|s| s.id.clone()).collect()
    }

    #[test]
    fn the_folders_sessions_come_first_the_innermost_first() {
        let sessions = [
            info("blog", "/w/blog", 90),
            info("site-old", "/w/site", 10),
            info("worktree", "/w/site/.worktrees/fix", 5),
            info("site", "/w/site/", 50),
            info("other", "/w/other", 70),
        ];
        // In a worktree: its session, then the repo's by activity, then the rest by activity.
        let list = ordered(&sessions, "/w/site/.worktrees/fix/a.ts");
        assert_eq!(
            ids(&list),
            ["worktree", "site", "site-old", "blog", "other"]
        );
        // In no session's folder: by activity alone.
        let list = ordered(&sessions, "/elsewhere/a.ts");
        assert_eq!(
            ids(&list),
            ["blog", "other", "site", "site-old", "worktree"]
        );
    }

    #[test]
    fn a_pinned_session_wins_until_it_is_gone() {
        let sessions = [info("site", "/w/site", 5), info("blog", "/w/blog", 9)];
        let at =
            |pin: Option<&str>| pick(&sessions, pin, None, "/w/site/a.ts").map(|s| s.id.clone());
        assert_eq!(at(None).as_deref(), Some("site"));
        assert_eq!(at(Some("blog")).as_deref(), Some("blog"));
        assert_eq!(at(Some("gone")).as_deref(), Some("site"));
    }

    #[test]
    fn what_a_session_is_doing() {
        let with = |extra: Value| -> SessionInfo {
            let mut base = json!({
                "id": "s", "cwd": "/w", "createdAt": 0, "lastActivity": 0, "lastSeq": 0,
                "state": "idle", "queued": 0
            });
            base.as_object_mut()
                .unwrap()
                .extend(extra.as_object().unwrap().clone());
            serde_json::from_value(base).unwrap()
        };
        assert_eq!(kind(&with(json!({}))), "idle");
        assert_eq!(kind(&with(json!({"state": "running"}))), "running");
        assert_eq!(kind(&with(json!({"waitingOn": ["build"]}))), "running");
        assert_eq!(kind(&with(json!({"waitingOn": []}))), "idle");
        // A question open wins over the turn that waits for it.
        assert_eq!(
            kind(&with(json!({"state": "running", "asking": 1}))),
            "asking"
        );
        assert_eq!(kind(&with(json!({"asking": 0}))), "idle");
    }

    #[test]
    fn how_long_ago_in_one_unit() {
        let now = 10_000_000_000;
        let at = |secs: i64| ago(now, now - secs * 1000);
        assert_eq!(at(0), "now");
        assert_eq!(at(59), "now");
        assert_eq!(at(60), "1m");
        assert_eq!(at(3599), "59m");
        assert_eq!(at(3600), "1h");
        assert_eq!(at(86400 * 3), "3d");
        // A clock that disagrees with the daemon's isn't negative.
        assert_eq!(ago(now, now + 5000), "now");
    }

    #[test]
    fn the_list_says_which_is_current_and_pinned() {
        let sessions = [info("site", "/w/site", 5), info("blog", "/w/blog", 9)];
        let msg = message(&sessions, Some("blog"), None, "/w/site/a.ts", 100_000);
        assert_eq!(msg["current"], "blog");
        assert_eq!(msg["pinned"], "blog");
        assert_eq!(msg["sessions"][0]["id"], "site");
        assert_eq!(msg["sessions"][0]["here"], true);
        assert_eq!(msg["sessions"][1]["here"], false);
        let msg = message(&sessions, None, None, "/w/site/a.ts", 100_000);
        assert_eq!(msg["current"], "site");
        assert_eq!(msg["pinned"], Value::Null);
    }
}

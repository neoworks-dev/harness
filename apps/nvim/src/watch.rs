//! The session nvim works with, watched from startup: its live events feed follow mode, the
//! approvals waiting for the user (see [`crate::approvals`]) and `:NeoAsk` (see [`crate::ask`]).
//!
//! Which session it is follows [`crate::sessions::pick`] for nvim's folder. It is looked at again
//! when the user pins another, when a session appears or goes away, and after a reconnect. It
//! stays on the session it has while that still fits, so two sessions in one folder don't take
//! turns as they get busy.
//!
//! The daemon removes a session nobody wrote in once no client follows it, and a subscription
//! is a follower. So a session with nothing said in it isn't subscribed (the folder's fresh
//! session stays one for term to drop) until follow mode asks for it, or someone writes in it.

use std::sync::{Arc, Mutex, MutexGuard};

use neo_sdk::protocol::{SessionInfo, SessionState};
use neo_sdk::{Client, Error};

use crate::sessions;

/// What the replay of a session with questions open leaves out: only the questions in it matter.
const SKIPPED: &[&str] = &[
    "user_message",
    "agent_message_chunk",
    "agent_thought_chunk",
    "tool_call",
    "tool_call_update",
    "tool_result",
    "harness_message",
    "usage",
];

/// A session being watched.
#[derive(Debug, Clone, PartialEq)]
pub struct Watched {
    pub id: String,
    pub cwd: String,
    pub title: Option<String>,
}

impl Watched {
    fn of(s: &SessionInfo) -> Watched {
        Watched {
            id: s.id.clone(),
            cwd: s.cwd.clone(),
            title: s.title.clone(),
        }
    }
}

/// Whether nothing has been said in the session, so the daemon may drop it when nobody follows.
fn quiet(s: &SessionInfo) -> bool {
    s.preview.is_none()
        && s.parent.is_none()
        && s.queued == 0
        && s.asking.unwrap_or(0) == 0
        && s.state == SessionState::Idle
}

/// The session to watch: the one nvim works with in `cwd`, unless nothing was said in it (and
/// `follow` doesn't want it anyway). `current` is the one watched now: of sessions in the
/// innermost folder it stays on, and the user's pin always wins.
fn wanted<'a>(
    sessions: &'a [SessionInfo],
    pinned: Option<&str>,
    focus: Option<&str>,
    cwd: &str,
    current: Option<&str>,
    follow: bool,
) -> Option<&'a SessionInfo> {
    let best = sessions::pick(sessions, pinned, focus, cwd)?;
    let pinned_here = pinned.is_some_and(|id| id == best.id);
    let depth = |s: &SessionInfo| s.cwd.trim_end_matches('/').len();
    let staying = current
        .and_then(|id| sessions.iter().find(|s| s.id == id))
        .filter(|s| !pinned_here && sessions::holds(s, cwd) && depth(s) == depth(best));
    let pick = staying.unwrap_or(best);
    (follow || !quiet(pick)).then_some(pick)
}

fn subscribe(client: &Client, s: &SessionInfo) -> Result<(), Error> {
    if s.asking.unwrap_or(0) > 0 {
        // A question already open is the one thing from before that is wanted.
        client.subscribe_light(&s.id, 1, SKIPPED, &[])?;
    } else {
        client.subscribe(&s.id, s.last_seq + 1)?;
    }
    Ok(())
}

#[derive(Default)]
struct State {
    watched: Option<Watched>,
    /// A session subscribed for something that happens in it now (an ask), until that is over.
    extra: Option<Watched>,
    follow: bool,
}

/// What a look at the sessions changed.
#[derive(Debug, Default)]
pub struct Synced {
    /// Sessions no longer subscribed.
    pub left: Vec<String>,
    /// Why the new one couldn't be subscribed.
    pub error: Option<String>,
}

type Lookup = Box<dyn Fn() -> Option<String> + Send + Sync>;

pub struct Watch {
    client: Arc<Client>,
    cwd: String,
    pinned: Lookup,
    focus: Lookup,
    state: Mutex<State>,
}

impl Watch {
    /// For an nvim in `cwd`; `pinned` and `focus` say the session the user picked, and the
    /// agent's current one.
    pub fn new(client: Arc<Client>, cwd: &str, pinned: Lookup, focus: Lookup) -> Watch {
        Watch {
            client,
            cwd: cwd.to_string(),
            pinned,
            focus,
            state: Mutex::default(),
        }
    }

    fn state(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// The folder of `id`, when it is watched (or subscribed for an ask).
    pub fn folder(&self, id: &str) -> Option<String> {
        let st = self.state();
        [&st.watched, &st.extra]
            .into_iter()
            .flatten()
            .find(|w| w.id == id)
            .map(|w| w.cwd.clone())
    }

    /// The session watched now, while follow mode is on.
    pub fn following(&self) -> Option<Watched> {
        let st = self.state();
        st.follow.then(|| st.watched.clone()).flatten()
    }

    /// Looks at the sessions again and watches the one that fits now.
    pub fn sync(&self) -> Synced {
        self.look(None)
    }

    /// Follow mode on or off. On, the session is watched even when nothing was said in it;
    /// None when there is no session to follow (follow mode is then off).
    pub fn set_follow(&self, on: bool) -> (Option<Watched>, Synced) {
        let synced = self.look(Some(on));
        let mut st = self.state();
        if on && st.watched.is_none() {
            st.follow = false;
        }
        (st.watched.clone(), synced)
    }

    /// The session `id` went away.
    pub fn removed(&self, id: &str) -> Synced {
        let mut gone = {
            let mut st = self.state();
            let was = st.watched.as_ref().is_some_and(|w| w.id == id);
            if was {
                st.watched = None;
            }
            if st.extra.as_ref().is_some_and(|w| w.id == id) {
                st.extra = None;
            }
            if was { vec![id.to_string()] } else { vec![] }
        };
        let mut synced = self.look(None);
        gone.append(&mut synced.left);
        synced.left = gone;
        synced
    }

    /// Whether a changed session could change the one watched: one in nvim's folder, or the
    /// pinned one, that isn't the one watched already.
    pub fn concerns(&self, changed: &SessionInfo) -> bool {
        if self
            .state()
            .watched
            .as_ref()
            .is_some_and(|w| w.id == changed.id)
        {
            return false;
        }
        sessions::holds(changed, &self.cwd) || (self.pinned)().as_deref() == Some(&changed.id)
    }

    fn look(&self, follow: Option<bool>) -> Synced {
        let sessions = match self.client.list_sessions() {
            Ok(list) => list,
            Err(err) => {
                return Synced {
                    left: vec![],
                    error: Some(err.to_string()),
                };
            }
        };
        let mut st = self.state();
        if let Some(on) = follow {
            st.follow = on;
        }
        let pinned = (self.pinned)();
        let focus = (self.focus)();
        let current = st.watched.as_ref().map(|w| w.id.clone());
        let target = wanted(
            &sessions,
            pinned.as_deref(),
            focus.as_deref(),
            &self.cwd,
            current.as_deref(),
            st.follow,
        );
        let mut synced = Synced::default();
        if target.map(|s| s.id.as_str()) == current.as_deref() {
            return synced;
        }
        if let Some(old) = st.watched.take() {
            self.leave(&mut st, &old.id, &mut synced);
        }
        if let Some(s) = target {
            if st.extra.as_ref().is_some_and(|e| e.id == s.id) {
                st.extra = None;
                st.watched = Some(Watched::of(s));
            } else {
                match subscribe(&self.client, s) {
                    Ok(()) => st.watched = Some(Watched::of(s)),
                    Err(err) => synced.error = Some(err.to_string()),
                }
            }
        }
        synced
    }

    /// Stops watching `id`, unless an ask still needs it.
    fn leave(&self, st: &mut State, id: &str, synced: &mut Synced) {
        if st.extra.as_ref().is_some_and(|e| e.id == id) {
            return;
        }
        let _ = self.client.unsubscribe(id);
        synced.left.push(id.to_string());
    }

    /// Subscribes `s` for as long as an ask in it runs (see [`Watch::release`]): the session of
    /// the file asked from needn't be the one watched.
    pub fn ensure(&self, s: &SessionInfo) -> Result<(), Error> {
        let mut st = self.state();
        let has = |w: &Option<Watched>| w.as_ref().is_some_and(|w| w.id == s.id);
        if has(&st.watched) || has(&st.extra) {
            return Ok(());
        }
        if let Some(old) = st.extra.take()
            && !st.watched.as_ref().is_some_and(|w| w.id == old.id)
        {
            let _ = self.client.unsubscribe(&old.id);
        }
        self.client.subscribe(&s.id, s.last_seq + 1)?;
        st.extra = Some(Watched::of(s));
        Ok(())
    }

    /// The ask in `id` is over: it is unsubscribed unless it is the session watched.
    pub fn release(&self, id: &str) {
        let mut st = self.state();
        if st.extra.as_ref().is_some_and(|e| e.id == id) {
            st.extra = None;
            if !st.watched.as_ref().is_some_and(|w| w.id == id) {
                let _ = self.client.unsubscribe(id);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn session(id: &str, cwd: &str, said: bool) -> SessionInfo {
        let mut s = json!({
            "id": id, "cwd": cwd, "createdAt": 0, "lastActivity": 0, "lastSeq": 0,
            "state": "idle", "queued": 0
        });
        if said {
            s["preview"] = json!("hello");
        }
        serde_json::from_value(s).unwrap()
    }

    fn watch<'a>(
        sessions: &'a [SessionInfo],
        pinned: Option<&str>,
        current: Option<&str>,
        follow: bool,
    ) -> Option<&'a str> {
        wanted(sessions, pinned, None, "/w/site/src", current, follow).map(|s| s.id.as_str())
    }

    #[test]
    fn a_session_nobody_wrote_in_is_left_to_go_unless_followed() {
        let fresh = [session("site", "/w/site", false)];
        assert_eq!(watch(&fresh, None, None, false), None);
        // Follow mode wants it, and nothing else would keep it.
        assert_eq!(watch(&fresh, None, None, true), Some("site"));
        // Once something is said in it, it is watched.
        let said = [session("site", "/w/site", true)];
        assert_eq!(watch(&said, None, None, false), Some("site"));
        // Waiting for the user, or running a first turn, counts as said.
        let mut asking = session("site", "/w/site", false);
        asking.asking = Some(1);
        assert_eq!(watch(&[asking], None, None, false), Some("site"));
        let mut running = session("site", "/w/site", false);
        running.state = SessionState::Running;
        assert_eq!(watch(&[running], None, None, false), Some("site"));
    }

    #[test]
    fn nothing_in_the_folder_is_nothing_to_watch() {
        let sessions = [session("blog", "/w/blog", true)];
        assert_eq!(watch(&sessions, None, None, false), None);
        // A pinned one needn't be in the folder.
        assert_eq!(watch(&sessions, Some("blog"), None, false), Some("blog"));
        // A pin that is gone is the folder's again.
        let sessions = [session("site", "/w/site", true)];
        assert_eq!(watch(&sessions, Some("gone"), None, false), Some("site"));
    }

    #[test]
    fn it_stays_on_its_session_while_that_fits() {
        let mut busy = session("b", "/w/site", true);
        busy.last_activity = 99;
        let sessions = [session("a", "/w/site", true), busy];
        // The one active last is `b`, but `a` is watched and fits: no turns taken.
        assert_eq!(watch(&sessions, None, Some("a"), false), Some("a"));
        assert_eq!(watch(&sessions, None, None, false), Some("b"));
        // A session in a deeper folder is a better fit, and the pin beats staying.
        let sessions = [
            session("a", "/w/site", true),
            session("tree", "/w/site/src", true),
        ];
        assert_eq!(watch(&sessions, None, Some("a"), false), Some("tree"));
        assert_eq!(watch(&sessions, Some("a"), Some("tree"), false), Some("a"));
        // The watched one went away.
        let sessions = [session("b", "/w/site", true)];
        assert_eq!(watch(&sessions, None, Some("a"), false), Some("b"));
    }
}

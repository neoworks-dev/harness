//! `neo-nvim`: Neovim as a neo app. The Lua plugin (`lua/neo`) starts it as a job, one per nvim,
//! and the two speak JSON lines over its stdin and stdout; to the daemon it speaks the bus.
//!
//! nvim → here:
//! - `{"type":"send","text","file"}`: code for the agent, into the prompt of the session in the
//!   file's folder (see [`session_for`]).
//! - `{"type":"context","file","line"}`: what nvim shows now, for the agent's `<focus>`.
//! - `{"type":"saved","path"}`: the user wrote a file, for the other apps (`file.changed`).
//! - `{"type":"follow","on"}`: follow mode on (the session in nvim's folder) or off.
//! - `{"type":"pin","session"}`: the session this nvim works with, picked by the user, over the
//!   folder's (no session: back to the folder's).
//! - `{"type":"note","session","text"}`: what the user did, for the agent's next turn
//!   (`app.note`): they reverted lines it wrote.
//! - `{"type":"reply","id","result"}` or `{"type":"reply","id","error"}`: a call's answer.
//!
//! here → nvim:
//! - `{"type":"call","id","method","params"}`: a tool the agent called, for the plugin to run.
//! - `{"type":"changed","path","session"}`: someone else (the agent) changed a file: nvim
//!   reloads it and shows what changed to review.
//! - `{"type":"follow","path","line"}`: in follow mode, where the agent is now.
//! - `{"type":"follow_stopped"}`: follow mode couldn't start (no session in nvim's folder).
//! - `{"type":"ready","app"}`: registered under that name.
//! - `{"type":"notify","level","text"}`: something for the user (`vim.notify`).

mod follow;

use std::collections::{BTreeMap, HashMap};
use std::io::{self, BufRead, Write};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, mpsc};
use std::time::Duration;

use neo_sdk::protocol::{AppPresence, ConnectorInfo, ConnectorKind, McpEndpoint, SessionInfo};
use neo_sdk::tools::{Skill, Tool, ToolResult, ToolServer};
use neo_sdk::{Client, Options};
use serde_json::{Value, json};

/// How long a tool waits for nvim to answer.
const CALL_TIMEOUT: Duration = Duration::from_secs(10);

/// The plugin's end of the job: calls out, their answers back.
struct Nvim {
    out: Mutex<io::Stdout>,
    pending: Mutex<HashMap<u64, mpsc::Sender<Result<Value, String>>>>,
    next: AtomicU64,
}

impl Nvim {
    fn new() -> Self {
        Nvim {
            out: Mutex::new(io::stdout()),
            pending: Mutex::new(HashMap::new()),
            next: AtomicU64::new(1),
        }
    }

    fn write(&self, msg: &Value) {
        let mut out = self.out.lock().unwrap_or_else(|e| e.into_inner());
        // nvim gone: stdin ends too, and main returns.
        let _ = writeln!(out, "{msg}").and_then(|()| out.flush());
    }

    fn notify(&self, level: &str, text: &str) {
        self.write(&json!({"type": "notify", "level": level, "text": text}));
    }

    /// Runs `method` in nvim and waits for its answer.
    fn call(&self, method: &str, params: Value) -> Result<Value, String> {
        let id = self.next.fetch_add(1, Ordering::Relaxed);
        let (tx, rx) = mpsc::channel();
        self.pending().insert(id, tx);
        self.write(&json!({"type": "call", "id": id, "method": method, "params": params}));
        let answer = rx
            .recv_timeout(CALL_TIMEOUT)
            .unwrap_or_else(|_| Err("nvim didn't answer in 10 s".into()));
        self.pending().remove(&id);
        answer
    }

    fn answer(&self, id: u64, answer: Result<Value, String>) {
        if let Some(tx) = self.pending().remove(&id) {
            let _ = tx.send(answer);
        }
    }

    fn pending(
        &self,
    ) -> std::sync::MutexGuard<'_, HashMap<u64, mpsc::Sender<Result<Value, String>>>> {
        self.pending.lock().unwrap_or_else(|e| e.into_inner())
    }
}

fn lock<T>(m: &Mutex<T>) -> std::sync::MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

/// The session code from `path` goes to: of the sessions whose folder holds it, those in the
/// deepest folder (a worktree's over the repo's), then the agent's current one (`focus`), then
/// the one active last. None when no session works in a folder above it.
fn session_for<'a>(
    sessions: &'a [SessionInfo],
    focus: Option<&str>,
    path: &str,
) -> Option<&'a str> {
    let holds = |s: &&SessionInfo| {
        let dir = s.cwd.trim_end_matches('/');
        path == dir || path.starts_with(&format!("{dir}/"))
    };
    sessions
        .iter()
        .filter(holds)
        .max_by_key(|s| {
            (
                s.cwd.trim_end_matches('/').len(),
                Some(s.id.as_str()) == focus,
                s.last_activity,
            )
        })
        .map(|s| s.id.as_str())
}

/// `nvim`, or `nvim-2`… when another nvim is connected under that name (registering a taken
/// name would replace the other one).
fn pick_app_id(connectors: &[ConnectorInfo]) -> String {
    let taken = |name: &str| connectors.iter().any(|c| c.app == name && c.connected);
    std::iter::once("nvim".to_string())
        .chain((2..).map(|n| format!("nvim-{n}")))
        .find(|name| !taken(name))
        .expect("unbounded range")
}

fn presence(app: &str, cwd: &str, mcp: McpEndpoint) -> AppPresence {
    AppPresence {
        app: app.into(),
        kind: ConnectorKind::App,
        title: Some("Neovim".into()),
        open: true,
        context: Some(BTreeMap::from([("cwd".to_string(), cwd.to_string())])),
        mcp: Some(mcp),
        launch: None,
        home: None,
        pid: Some(i64::from(std::process::id())),
        templates: None,
        components: None,
        description: Some(
            "The user's Neovim, in a directory of theirs (its cwd): show them code in it, and \
             see what they are looking at."
                .into(),
        ),
    }
}

/// A tool that runs `method` in nvim with the call's arguments.
fn tool(nvim: &Arc<Nvim>, method: &'static str, description: &str, schema: Value) -> Tool {
    let nvim = Arc::clone(nvim);
    Tool::new(method, description, schema, move |args| {
        match nvim.call(method, args) {
            Ok(result) => ToolResult::structured(result.to_string(), result),
            Err(err) => ToolResult::error(err),
        }
    })
}

fn tools(nvim: &Arc<Nvim>) -> Vec<Tool> {
    vec![
        tool(
            nvim,
            "show",
            "Show the user a place in the code: opens the file in their current window at the \
             line, highlights the lines and puts the note beside them.",
            json!({
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Absolute, or relative to nvim's cwd."},
                    "line": {"type": "integer", "minimum": 1},
                    "end_line": {"type": "integer", "minimum": 1, "description": "The last line to highlight. Default: line."},
                    "note": {"type": "string", "description": "One short line shown beside the code."}
                },
                "required": ["path", "line"]
            }),
        ),
        tool(
            nvim,
            "locations",
            "Give the user a list of places to step through (nvim's quickfix list): related \
             code, callers, every use of something.",
            json!({
                "type": "object",
                "properties": {
                    "title": {"type": "string"},
                    "items": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "path": {"type": "string"},
                                "line": {"type": "integer", "minimum": 1},
                                "text": {"type": "string", "description": "Why this place, one short line."}
                            },
                            "required": ["path", "line"]
                        }
                    }
                },
                "required": ["items"]
            }),
        ),
        tool(
            nvim,
            "view",
            "What the user is looking at in nvim: the file, the cursor, the lines in sight and \
             what they have selected.",
            json!({"type": "object", "properties": {}}),
        ),
    ]
}

fn main() {
    let cwd = std::env::args()
        .skip_while(|a| a != "--cwd")
        .nth(1)
        .or_else(|| {
            std::env::current_dir()
                .ok()
                .map(|d| d.display().to_string())
        })
        .unwrap_or_default();
    let nvim = Arc::new(Nvim::new());

    let mut options = Options::new("nvim");
    options.reconnect = true;
    let client = match Client::connect(options) {
        Ok(client) => client,
        Err(neo_sdk::Error::DaemonDown) => {
            nvim.notify("warn", "neo: the daemon isn't running");
            std::process::exit(1);
        }
        Err(err) => {
            nvim.notify("error", &format!("neo: {err}"));
            std::process::exit(1);
        }
    };
    let app = pick_app_id(&client.list_connectors().unwrap_or_default());
    let server = match ToolServer::start(&app, None, tools(&nvim)) {
        Ok(server) => server.with_skills(vec![Skill::new(
            "editor",
            "Working beside the user in their Neovim: showing them code, their unsaved edits",
            include_str!("../skills/editor.md"),
        )]),
        Err(err) => {
            nvim.notify("error", &format!("neo: serving tools: {err}"));
            std::process::exit(1);
        }
    };
    if let Err(err) = client.set_presence(presence(&app, &cwd, server.endpoint())) {
        nvim.notify("error", &format!("neo: registering: {err}"));
        std::process::exit(1);
    }
    nvim.write(&json!({"type": "ready", "app": app}));

    // Files changed by others (the agent's edits), for nvim to reload.
    let events = client.events();
    let changes = Arc::clone(&nvim);
    let me = app.clone();
    // The agent's current session, which code goes to among sessions in one folder.
    let focus: Arc<Mutex<Option<String>>> = Arc::default();
    // The session follow mode follows, and its folder.
    let following: Arc<Mutex<Option<(String, String)>>> = Arc::default();
    {
        let focus = Arc::clone(&focus);
        let following = Arc::clone(&following);
        std::thread::spawn(move || {
            while let Ok(event) = events.recv_blocking() {
                match event {
                    neo_sdk::Event::FileChanged(c) if c.app.as_deref() != Some(me.as_str()) => {
                        let msg = json!({"type": "changed", "path": c.path, "session": c.session});
                        changes.write(&msg);
                    }
                    neo_sdk::Event::Focus(f) => *lock(&focus) = Some(f.session),
                    neo_sdk::Event::Session(record) => {
                        let followed = lock(&following).clone();
                        if let Some((session, dir)) = followed
                            && session == record.session
                            && let Some(at) = follow::place(&record.event, &dir)
                        {
                            changes.write(
                                &json!({"type": "follow", "path": at.path, "line": at.line}),
                            );
                        }
                    }
                    _ => {}
                }
            }
        });
    }
    // The session the user picked for this nvim (`{"type":"pin","session"}`), over the folder's.
    let pinned: Arc<Mutex<Option<String>>> = Arc::default();
    // The session code from `from` goes to: the pinned one while it exists, else the one
    // session_for picks; None with nvim told why.
    let session_of = |from: &str| -> Option<SessionInfo> {
        let sessions = client
            .list_sessions()
            .map_err(|err| nvim.notify("error", &format!("neo: {err}")))
            .ok()?;
        let pin = lock(&pinned).clone();
        if let Some(s) = pin.and_then(|id| sessions.iter().find(|s| s.id == id)) {
            return Some(s.clone());
        }
        let current = lock(&focus).clone();
        let found = session_for(&sessions, current.as_deref(), from)
            .and_then(|id| sessions.iter().find(|s| s.id == id).cloned());
        if found.is_none() {
            nvim.notify(
                "warn",
                &format!("neo: no session works in a folder of {from}"),
            );
        }
        found
    };

    for line in io::stdin().lock().lines() {
        let Ok(line) = line else { break };
        let Ok(msg) = serde_json::from_str::<Value>(&line) else {
            continue;
        };
        match msg["type"].as_str() {
            Some("send") => {
                let text = msg["text"].as_str().unwrap_or_default();
                // From the file's folder; an unnamed buffer's from nvim's.
                let from = msg["file"]
                    .as_str()
                    .filter(|f| !f.is_empty())
                    .unwrap_or(&cwd);
                let Some(session) = session_of(from) else {
                    continue;
                };
                if let Err(err) = client.draft(&app, Some(&session.id), text) {
                    nvim.notify("error", &format!("neo: {err}"));
                }
            }
            // The user picked a session for this nvim (none: back to the folder's).
            Some("pin") => *lock(&pinned) = msg["session"].as_str().map(str::to_string),
            // Follow mode on: the session in nvim's folder, from its next event.
            Some("follow") if msg["on"].as_bool() == Some(true) => {
                let Some(session) = session_of(&cwd) else {
                    nvim.write(&json!({"type": "follow_stopped"}));
                    continue;
                };
                if let Some((old, _)) = lock(&following).take() {
                    let _ = client.unsubscribe(&old);
                }
                match client.subscribe(&session.id, session.last_seq + 1) {
                    Ok(_) => {
                        let title = session.title.clone().unwrap_or_else(|| session.id.clone());
                        *lock(&following) = Some((session.id, session.cwd));
                        nvim.notify("info", &format!("neo: following {title}"));
                    }
                    Err(err) => {
                        nvim.write(&json!({"type": "follow_stopped"}));
                        nvim.notify("error", &format!("neo: {err}"));
                    }
                }
            }
            Some("follow") => {
                if let Some((old, _)) = lock(&following).take() {
                    let _ = client.unsubscribe(&old);
                }
            }
            // What the user did that the agent should know (they reverted its lines).
            Some("note") => {
                let text = msg["text"].as_str().unwrap_or_default();
                if let Err(err) = client.note(&app, msg["session"].as_str(), text) {
                    nvim.notify("error", &format!("neo: {err}"));
                }
            }
            Some("context") => {
                let mut context = BTreeMap::from([("cwd".to_string(), cwd.clone())]);
                for key in ["file", "line"] {
                    match &msg[key] {
                        Value::String(s) => context.insert(key.into(), s.clone()),
                        Value::Number(n) => context.insert(key.into(), n.to_string()),
                        _ => None,
                    };
                }
                let _ = client.set_context(&app, context);
            }
            Some("saved") => {
                if let Some(path) = msg["path"].as_str() {
                    let _ = client.file_changed(path);
                }
            }
            Some("reply") => {
                let Some(id) = msg["id"].as_u64() else {
                    continue;
                };
                let answer = match msg["error"].as_str() {
                    Some(err) => Err(err.to_string()),
                    None => Ok(msg["result"].clone()),
                };
                nvim.answer(id, answer);
            }
            _ => {}
        }
    }
    // nvim quit: the app closes with it.
    let mut closed = presence(&app, &cwd, server.endpoint());
    closed.open = false;
    let _ = client.set_presence(closed);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn code_goes_to_the_session_in_its_folder() {
        let session = |id: &str, cwd: &str, last: i64| -> SessionInfo {
            serde_json::from_value(json!({
                "id": id, "cwd": cwd, "createdAt": 0, "lastActivity": last, "lastSeq": 0,
                "state": "idle", "queued": 0
            }))
            .unwrap()
        };
        let sessions = [
            session("site", "/w/site", 5),
            session("site-old", "/w/site/", 1),
            session("worktree", "/w/site/.worktrees/fix", 2),
            session("blog", "/w/blog", 9),
        ];
        let to = |focus: Option<&str>, path: &str| session_for(&sessions, focus, path);
        // Its folder's, not the agent's current one elsewhere; the one active last.
        assert_eq!(to(Some("blog"), "/w/site/src/a.ts"), Some("site"));
        // Of two in the folder, the agent's.
        assert_eq!(to(Some("site-old"), "/w/site/src/a.ts"), Some("site-old"));
        // A worktree's session over the repo's.
        assert_eq!(
            to(Some("site"), "/w/site/.worktrees/fix/a.ts"),
            Some("worktree")
        );
        // A folder that only starts the same isn't it; none above it is none.
        assert_eq!(to(None, "/w/site2/a.ts"), None);
        assert_eq!(to(None, "/w/blog"), Some("blog"));
    }

    #[test]
    fn a_second_nvim_takes_the_next_free_name() {
        let connected = |app: &str| -> ConnectorInfo {
            serde_json::from_value(json!({
                "app": app, "kind": "app", "connected": true, "v": 1, "tools": []
            }))
            .unwrap()
        };
        assert_eq!(pick_app_id(&[]), "nvim");
        assert_eq!(pick_app_id(&[connected("nvim")]), "nvim-2");
        assert_eq!(
            pick_app_id(&[connected("nvim"), connected("nvim-2")]),
            "nvim-3"
        );
    }
}

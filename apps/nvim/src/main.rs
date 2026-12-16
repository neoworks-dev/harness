//! `neo-nvim`: Neovim as a neo app. The Lua plugin (`lua/neo`) starts it as a job, one per nvim,
//! and the two speak JSON lines over its stdin and stdout; to the daemon it speaks the bus.
//!
//! nvim → here:
//! - `{"type":"send","text","file"}`: code for the agent, into the prompt of the session in the
//!   file's folder (see [`session_for`]).
//! - `{"type":"context","file","line"}`: what nvim shows now, for the agent's `<focus>`.
//! - `{"type":"saved","path"}`: the user wrote a file, for the other apps (`file.changed`).
//! - `{"type":"follow","on"}`: follow mode on (the session in nvim's folder) or off.
//! - `{"type":"ask","text","file"}`: a question for the agent of the file's session, its reply
//!   streamed back (see [`ask`]).
//! - `{"type":"answer","id","allow","always"}`: the user's answer to an edit the agent waits to
//!   write or keep (see [`approvals`]).
//! - `{"type":"pin","session"}`: the session this nvim works with, picked by the user, over the
//!   folder's (no session: back to the folder's). With `"show":true` the agent moves to it, in
//!   the app it is in, so term shows it.
//! - `{"type":"sessions"}`: the sessions to pick from, answered with `sessions`.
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
//! - `{"type":"approval",…}` and `{"type":"approval_done",…}`: an edit waits for the user's
//!   answer, and it was answered (see [`approvals`]).
//! - `{"type":"ask_chunk","text"}`, `{"type":"ask_end","stop","error"}` and
//!   `{"type":"ask_failed"}`: the reply to an `ask` (see [`ask`]).
//! - `{"type":"ready","app"}`: registered under that name.
//! - `{"type":"notify","level","text"}`: something for the user (`vim.notify`).
//! - `{"type":"status","session","title","state","asking","queued"}`: the state of the session
//!   nvim works with, whenever it changes (`session` null: none), for the statusline
//!   (see [`status`]).
//! - `{"type":"sessions","sessions","current","pinned"}`: the answer to `sessions`, in picking
//!   order (see [`sessions`]).

mod approvals;
mod ask;
mod follow;
mod sessions;
mod status;
mod watch;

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
    sessions
        .iter()
        .filter(|s| crate::sessions::holds(s, path))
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
        tools: None,
        skills: None,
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
        tool(
            nvim,
            "diagnostics",
            "Put your findings on a file in the user's nvim as diagnostics, where they see them \
             in the code and step through them: a review's remarks, the problems you found. \
             Replaces the ones you set on that file before, unless `add`.",
            json!({
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Absolute, or relative to nvim's cwd."},
                    "items": {
                        "type": "array",
                        "items": {
                            "type": "object",
                            "properties": {
                                "line": {"type": "integer", "minimum": 1},
                                "end_line": {"type": "integer", "minimum": 1, "description": "Default: line."},
                                "col": {"type": "integer", "minimum": 1, "description": "Default: the start of the line."},
                                "end_col": {"type": "integer", "minimum": 1, "description": "The last column, inclusive. Default: the end of the line."},
                                "severity": {"type": "string", "enum": ["error", "warning", "info", "hint"]},
                                "message": {"type": "string"}
                            },
                            "required": ["line", "severity", "message"]
                        }
                    },
                    "add": {"type": "boolean", "description": "Keep the findings already on the file and add these."}
                },
                "required": ["path", "items"]
            }),
        ),
        tool(
            nvim,
            "clear_diagnostics",
            "Take your findings (see `diagnostics`) off a file, or off all files.",
            json!({
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "Default: all files."}
                }
            }),
        ),
    ]
}

/// Sessions that are no longer watched: their questions aren't nvim's to answer any more.
fn left(synced: &watch::Synced, approvals: &Mutex<approvals::Approvals>, nvim: &Nvim) {
    for session in &synced.left {
        for msg in lock(approvals).forget(session) {
            nvim.write(&msg);
        }
    }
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
    let client = Arc::new(client);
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

    // The state of the session nvim works with, for its statusline, and the session picker's
    // list. Loaded before the events are read, which then keep it up to date.
    let status = Arc::new(status::Status::new(&cwd));
    if let Ok(list) = client.list_sessions()
        && let Some(msg) = status.reload(list)
    {
        nvim.write(&msg);
    }

    // Files changed by others (the agent's edits), for nvim to reload.
    let events = client.events();
    let changes = Arc::clone(&nvim);
    let me = app.clone();
    // The agent's current session, which code goes to among sessions in one folder.
    let focus: Arc<Mutex<Option<String>>> = Arc::default();
    // The session nvim works with is watched from the start: its events feed follow mode, the
    // approvals waiting for the user and asks.
    let watch = {
        let (status, focus) = (Arc::clone(&status), Arc::clone(&focus));
        Arc::new(watch::Watch::new(
            Arc::clone(&client),
            &cwd,
            Box::new(move || status.pinned()),
            Box::new(move || lock(&focus).clone()),
        ))
    };
    let approvals: Arc<Mutex<approvals::Approvals>> = Arc::default();
    let asked: Arc<Mutex<ask::Ask>> = Arc::default();
    {
        let focus = Arc::clone(&focus);
        let status = Arc::clone(&status);
        let watch = Arc::clone(&watch);
        let approvals = Arc::clone(&approvals);
        let asked = Arc::clone(&asked);
        std::thread::spawn(move || {
            while let Ok(event) = events.recv_blocking() {
                let told = match &event {
                    neo_sdk::Event::SessionChanged(info) => status.changed(info.clone()),
                    neo_sdk::Event::SessionRemoved(id) => status.removed(id),
                    neo_sdk::Event::Focus(f) => status.focus(f),
                    _ => None,
                };
                if let Some(msg) = told {
                    changes.write(&msg);
                }
                match event {
                    neo_sdk::Event::FileChanged(c) if c.app.as_deref() != Some(me.as_str()) => {
                        let msg = json!({"type": "changed", "path": c.path, "session": c.session});
                        changes.write(&msg);
                    }
                    neo_sdk::Event::Focus(f) => *lock(&focus) = Some(f.session),
                    neo_sdk::Event::Session(record) => {
                        if let Some(dir) = watch.folder(&record.session) {
                            let following = watch.following();
                            if following.is_some_and(|w| w.id == record.session)
                                && let Some(at) = follow::place(&record.event, &dir)
                            {
                                changes.write(
                                    &json!({"type": "follow", "path": at.path, "line": at.line}),
                                );
                            }
                            let waiting =
                                lock(&approvals).event(&record.session, &record.event, &dir);
                            for msg in waiting {
                                changes.write(&msg);
                            }
                        }
                        let reply = lock(&asked).event(&record.session, &record.event);
                        for msg in &reply.messages {
                            changes.write(msg);
                        }
                        if let Some(session) = reply.done {
                            watch.release(&session);
                        }
                    }
                    // A replay is over: the questions still open in it wait for the user.
                    neo_sdk::Event::Subscribed { session, .. } => {
                        for msg in lock(&approvals).live(&session.id, &session.cwd) {
                            changes.write(&msg);
                        }
                    }
                    // Sessions come and go, and the one nvim works with may be another now.
                    neo_sdk::Event::SessionChanged(info) if watch.concerns(&info) => {
                        left(&watch.sync(), &approvals, &changes);
                    }
                    neo_sdk::Event::SessionRemoved(id) => {
                        left(&watch.removed(&id), &approvals, &changes);
                    }
                    neo_sdk::Event::Connection(true) => {
                        left(&watch.sync(), &approvals, &changes);
                    }
                    _ => {}
                }
            }
        });
    }
    // The session code from `from` goes to: the one the user picked for this nvim
    // (`{"type":"pin","session"}`) while it exists, else the one session_for picks; None with
    // nvim told why.
    let session_of = |from: &str| -> Option<SessionInfo> {
        let sessions = client
            .list_sessions()
            .map_err(|err| nvim.notify("error", &format!("neo: {err}")))
            .ok()?;
        let pin = status.pinned();
        let current = lock(&focus).clone();
        let found = sessions::pick(&sessions, pin.as_deref(), current.as_deref(), from).cloned();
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
            // The user picked a session for this nvim (none: back to the folder's). With `show`
            // the agent goes to it too, in the app it is in: term follows it there.
            Some("pin") => {
                let told = status.pin(msg["session"].as_str().map(str::to_string));
                if let Some(told) = told {
                    nvim.write(&told);
                }
                left(&watch.sync(), &approvals, &nvim);
                if msg["show"].as_bool() == Some(true)
                    && let Some(session) = status.current()
                {
                    let in_app = status.focus_app().filter(|a| *a != app);
                    if let Err(err) = client.move_agent(in_app.as_deref(), Some(&session)) {
                        nvim.notify("error", &format!("neo: {err}"));
                    }
                }
            }
            // The sessions to pick from, the folder's first.
            Some("sessions") => match client.list_sessions() {
                Ok(list) => {
                    if let Some(told) = status.reload(list) {
                        nvim.write(&told);
                    }
                    let now = std::time::SystemTime::now()
                        .duration_since(std::time::UNIX_EPOCH)
                        .map_or(0, |d| d.as_millis() as i64);
                    nvim.write(&status.picker(now));
                }
                Err(err) => nvim.notify("error", &format!("neo: {err}")),
            },
            // Follow mode on: the places of the watched session's next events, shown. The
            // watch itself runs without it.
            Some("follow") if msg["on"].as_bool() == Some(true) => {
                let (watched, synced) = watch.set_follow(true);
                left(&synced, &approvals, &nvim);
                if let Some(w) = watched {
                    nvim.notify(
                        "info",
                        &format!("neo: following {}", w.title.unwrap_or(w.id)),
                    );
                } else {
                    nvim.write(&json!({"type": "follow_stopped"}));
                    match synced.error {
                        Some(err) => nvim.notify("error", &format!("neo: {err}")),
                        None => nvim.notify(
                            "warn",
                            &format!("neo: no session works in a folder of {cwd}"),
                        ),
                    }
                }
            }
            Some("follow") => left(&watch.set_follow(false).1, &approvals, &nvim),
            // A question for the agent of the file's session, its reply sent back as it comes.
            Some("ask") => {
                let text = msg["text"].as_str().unwrap_or_default();
                let from = msg["file"]
                    .as_str()
                    .filter(|f| !f.is_empty())
                    .unwrap_or(&cwd);
                let failed = |why: Option<String>| {
                    if let Some(why) = why {
                        nvim.notify("error", &format!("neo: {why}"));
                    }
                    nvim.write(&json!({"type": "ask_failed"}));
                };
                let Some(session) = session_of(from) else {
                    failed(None);
                    continue;
                };
                // Commands (`/model`) start no turn to stream.
                let command = text.trim_start().starts_with('/');
                if let Err(err) = watch.ensure(&session) {
                    failed(Some(err.to_string()));
                    continue;
                }
                if !command {
                    lock(&asked).start(&session.id, &app, text);
                }
                if let Err(err) = client.input(&session.id, &app, text, &[]) {
                    lock(&asked).cancel();
                    watch.release(&session.id);
                    failed(Some(err.to_string()));
                } else if command {
                    watch.release(&session.id);
                    nvim.write(&json!({"type": "ask_end", "stop": "command", "error": null}));
                }
            }
            // The user answered an edit the agent waits to write or keep.
            Some("answer") => {
                let Some(id) = msg["id"].as_str() else {
                    continue;
                };
                let allow = msg["allow"].as_bool() == Some(true);
                let always = msg["always"].as_bool() == Some(true);
                let answer = lock(&approvals).answer(id, allow, always);
                match answer {
                    Ok(a) => {
                        if let Err(err) = client.action(&a.session, &a.item, a.action, Some(a.args))
                        {
                            nvim.notify("error", &format!("neo: {err}"));
                        }
                    }
                    Err(why) => nvim.notify("info", &format!("neo: {why}")),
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
                if let Some(told) = status.at(msg["file"].as_str().unwrap_or_default()) {
                    nvim.write(&told);
                }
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

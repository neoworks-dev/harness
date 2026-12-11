//! Follow mode: the file and line each of the agent's tool calls is at, for nvim to show as it
//! works. A read or an edit names a file in its input (`path` for neo's tools, `file_path` for
//! Claude Code's, `offset` the line a read starts at); a finished edit's diff says where it
//! changed the file.

use neo_sdk::protocol::{SessionEvent, ToolCallContent};
use serde_json::Value;

/// A place in a file: absolute path and line (1-based).
#[derive(Debug, PartialEq, Eq)]
pub struct Place {
    pub path: String,
    pub line: i64,
}

/// Where `event` puts the agent, paths relative to `cwd` (the session's) made absolute. None
/// for an event that names no file.
pub fn place(event: &SessionEvent, cwd: &str) -> Option<Place> {
    match event {
        SessionEvent::ToolCall(call) => from_input(call.raw_input.as_ref()?, cwd),
        SessionEvent::ToolCallUpdate(update) => {
            let diff = update.content.as_ref()?.iter().find_map(|c| match c {
                ToolCallContent::DiffContent(d) => Some(d),
                _ => None,
            })?;
            let line = first_changed(diff.old_text.as_deref().unwrap_or(""), &diff.new_text);
            Some(Place {
                path: absolute(&diff.path, cwd),
                line,
            })
        }
        _ => None,
    }
}

fn from_input(input: &Value, cwd: &str) -> Option<Place> {
    let path = ["path", "file_path", "filePath", "file"]
        .iter()
        .find_map(|k| input.get(k)?.as_str())
        .filter(|p| !p.is_empty())?;
    let line = ["offset", "line", "start_line"]
        .iter()
        .find_map(|k| input.get(k)?.as_i64())
        .unwrap_or(1)
        .max(1);
    Some(Place {
        path: absolute(path, cwd),
        line,
    })
}

pub fn absolute(path: &str, cwd: &str) -> String {
    if path.starts_with('/') {
        path.to_string()
    } else {
        format!(
            "{}/{}",
            cwd.trim_end_matches('/'),
            path.trim_start_matches("./")
        )
    }
}

/// The first line of `new` that differs from `old` (1-based); 1 when they are the same. An
/// edit's diff may be only the snippet it replaced, so the line is within the snippet then.
fn first_changed(old: &str, new: &str) -> i64 {
    let same = old
        .lines()
        .zip(new.lines())
        .take_while(|(a, b)| a == b)
        .count();
    i64::try_from(same).unwrap_or(0) + 1
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn event(v: Value) -> SessionEvent {
        serde_json::from_value(v).unwrap()
    }

    #[test]
    fn a_read_is_at_its_file_and_offset_whoever_made_it() {
        let neo = event(json!({
            "type": "tool_call", "toolCallId": "1", "title": "read", "kind": "read",
            "status": "pending", "rawInput": {"path": "src/a.ts", "offset": 40}
        }));
        assert_eq!(
            place(&neo, "/w/site/"),
            Some(Place {
                path: "/w/site/src/a.ts".into(),
                line: 40
            })
        );
        let claude = event(json!({
            "type": "tool_call", "toolCallId": "2", "title": "Read", "kind": "read",
            "status": "pending", "rawInput": {"file_path": "/w/site/b.ts"}
        }));
        assert_eq!(
            place(&claude, "/w/site"),
            Some(Place {
                path: "/w/site/b.ts".into(),
                line: 1
            })
        );
    }

    #[test]
    fn an_edit_is_where_its_diff_starts_to_differ() {
        let edit = event(json!({
            "type": "tool_call_update", "toolCallId": "1", "status": "completed",
            "content": [{"type": "diff", "path": "/w/a.ts", "oldText": "a\nb\nc\n", "newText": "a\nb\nX\n"}]
        }));
        assert_eq!(
            place(&edit, "/w"),
            Some(Place {
                path: "/w/a.ts".into(),
                line: 3
            })
        );
    }

    #[test]
    fn a_call_that_names_no_file_is_nowhere() {
        let bash = event(json!({
            "type": "tool_call", "toolCallId": "1", "title": "bash", "kind": "execute",
            "status": "pending", "rawInput": {"command": "ls"}
        }));
        assert_eq!(place(&bash, "/w"), None);
    }
}

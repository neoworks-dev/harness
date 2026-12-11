//! `:NeoAsk`: a question for the session's agent, and its reply streamed back for nvim to show.
//!
//! The question goes in as the user's input like any typed in term, so term shows it in the chat.
//! The reply is what the session's own agent says in the turn that answers it: guests and
//! subagents write their messages with an `agent` field, which is left out. Inputs queue behind
//! a turn that runs, so nothing is taken until the turn with the question starts.
//!
//! to nvim: `{"type":"ask_chunk","text"}` as the agent writes, then `{"type":"ask_end","stop",
//! "error"}` when its turn is over, or `{"type":"ask_failed"}` when the question couldn't be sent.

use neo_sdk::protocol::{SessionEvent, StopReason};
use serde_json::{Value, json};

#[derive(PartialEq)]
enum Phase {
    /// Sent, its turn not started.
    Sent,
    /// Its turn runs.
    Streaming,
}

struct State {
    session: String,
    app: String,
    text: String,
    phase: Phase,
    /// The message the last chunk belonged to.
    message: Option<String>,
}

/// What an event of the session made of the question.
#[derive(Debug, Default, PartialEq)]
pub struct Out {
    pub messages: Vec<Value>,
    /// The session of the question whose turn ended.
    pub done: Option<String>,
}

#[derive(Default)]
pub struct Ask {
    state: Option<State>,
}

impl Ask {
    /// `text` is about to go into `session` as input of `app`. Replaces a question before it.
    pub fn start(&mut self, session: &str, app: &str, text: &str) {
        self.state = Some(State {
            session: session.to_string(),
            app: app.to_string(),
            text: text.to_string(),
            phase: Phase::Sent,
            message: None,
        });
    }

    /// The input wasn't taken.
    pub fn cancel(&mut self) {
        self.state = None;
    }

    pub fn event(&mut self, session: &str, event: &SessionEvent) -> Out {
        let mut out = Out::default();
        let Some(state) = self.state.as_mut().filter(|s| s.session == session) else {
            return out;
        };
        match event {
            // Queued questions of one app are joined into one message, so it holds ours.
            SessionEvent::UserMessage(m)
                if state.phase == Phase::Sent
                    && m.app == state.app
                    && m.text.contains(&state.text) =>
            {
                state.phase = Phase::Streaming;
            }
            SessionEvent::AgentMessageChunk(c)
                if state.phase == Phase::Streaming && c.agent.is_none() =>
            {
                let new = state.message.as_deref().is_some_and(|m| m != c.message_id);
                let text = if new {
                    format!("\n\n{}", c.text)
                } else {
                    c.text.clone()
                };
                state.message = Some(c.message_id.clone());
                out.messages
                    .push(json!({"type": "ask_chunk", "text": text}));
            }
            SessionEvent::TurnEnded(t) if state.phase == Phase::Streaming => {
                let stop = match t.stop_reason {
                    StopReason::EndTurn => "end_turn",
                    StopReason::MaxTokens => "max_tokens",
                    StopReason::Cancelled => "cancelled",
                    StopReason::Refusal => "refusal",
                    StopReason::Error => "error",
                };
                out.messages
                    .push(json!({"type": "ask_end", "stop": stop, "error": t.error}));
                out.done = Some(state.session.clone());
                self.state = None;
            }
            _ => {}
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn event(v: Value) -> SessionEvent {
        serde_json::from_value(v).unwrap()
    }

    fn user(app: &str, text: &str) -> SessionEvent {
        event(json!({"type": "user_message", "app": app, "text": text}))
    }

    fn chunk(message: &str, text: &str, agent: Option<&str>) -> SessionEvent {
        let mut c = json!({"type": "agent_message_chunk", "messageId": message, "text": text});
        if let Some(agent) = agent {
            c["agent"] = json!(agent);
        }
        event(c)
    }

    fn end(stop: &str) -> SessionEvent {
        event(json!({"type": "turn_ended", "stopReason": stop}))
    }

    fn texts(out: &Out) -> Vec<&str> {
        out.messages
            .iter()
            .filter_map(|m| m["text"].as_str())
            .collect()
    }

    #[test]
    fn the_reply_of_the_turn_with_the_question_streams_until_it_ends() {
        let mut ask = Ask::default();
        ask.start("site", "nvim", "why?");
        // A turn that was running before ours says nothing to us, and ends without a word.
        assert_eq!(ask.event("site", &chunk("m0", "old", None)), Out::default());
        assert_eq!(ask.event("site", &end("end_turn")), Out::default());
        // Others' input in between, then ours.
        assert_eq!(
            ask.event("site", &user("terminal", "why? no")),
            Out::default()
        );
        assert_eq!(
            ask.event("site", &user("nvim", "@a.ts:1 why?")),
            Out::default()
        );
        let first = ask.event("site", &chunk("m1", "Because ", None));
        let second = ask.event("site", &chunk("m1", "of this.", None));
        assert_eq!(texts(&first), ["Because "]);
        assert_eq!(texts(&second), ["of this."]);
        // A second message of the turn starts a new paragraph.
        assert_eq!(
            texts(&ask.event("site", &chunk("m2", "Also.", None))),
            ["\n\nAlso."]
        );
        let last = ask.event("site", &end("end_turn"));
        assert_eq!(last.messages[0]["type"], "ask_end");
        assert_eq!(last.messages[0]["stop"], "end_turn");
        assert_eq!(last.done.as_deref(), Some("site"));
        // Over: nothing more is taken.
        assert_eq!(
            ask.event("site", &chunk("m3", "late", None)),
            Out::default()
        );
    }

    #[test]
    fn guests_and_other_sessions_are_not_the_reply() {
        let mut ask = Ask::default();
        ask.start("site", "nvim", "why?");
        ask.event("site", &user("nvim", "why?"));
        assert_eq!(
            ask.event("site", &chunk("g1", "from claude", Some("claude"))),
            Out::default()
        );
        assert_eq!(
            ask.event("blog", &chunk("m1", "elsewhere", None)),
            Out::default()
        );
        assert_eq!(
            texts(&ask.event("site", &chunk("m1", "mine", None))),
            ["mine"]
        );
    }

    #[test]
    fn a_turn_that_fails_says_so() {
        let mut ask = Ask::default();
        ask.start("site", "nvim", "why?");
        ask.event("site", &user("nvim", "why?"));
        let out = ask.event(
            "site",
            &event(json!({"type": "turn_ended", "stopReason": "error", "error": "no key"})),
        );
        assert_eq!(out.messages[0]["stop"], "error");
        assert_eq!(out.messages[0]["error"], "no key");
    }

    #[test]
    fn an_input_that_was_not_taken_is_forgotten() {
        let mut ask = Ask::default();
        ask.start("site", "nvim", "why?");
        ask.cancel();
        ask.event("site", &user("nvim", "why?"));
        assert_eq!(ask.event("site", &chunk("m1", "x", None)), Out::default());
    }
}

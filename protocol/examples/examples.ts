// Example bus frames. Typed against the generated TS types (so tsc checks them), written to
// protocol/examples/*.json by `task codegen`, and decoded/re-encoded by the Go round-trip test.
// Add one whenever a schema gains a type or field.
import type { Envelope, Terminal } from "../gen/types.ts";

const session = "s_7k2m9q4x1c";
const terminal: Terminal = {
  terminal: "t_3f9a2c",
  cwd: "/home/user/site",
  shell: "/usr/bin/fish",
  cols: 80,
  rows: 24,
  createdAt: 1760565600000,
};

export const examples: Record<string, Envelope> = {
  "bus-hello": { topic: "bus.hello", payload: { protocol: 1, client: "cli" } },
  "bus-welcome": {
    topic: "bus.welcome",
    payload: { protocol: 1, daemonVersion: "0.1.0", pid: 4242, startedAt: 1760565600000 },
  },
  "bus-ack": { topic: "bus.ack", id: "3" },
  "bus-error": {
    topic: "bus.error",
    id: "4",
    payload: { code: "not_found", message: "no session s_nope" },
  },
  "bus-error-no-id": {
    topic: "bus.error",
    payload: { code: "bad_request", message: "frame is not valid JSON" },
  },
  "session-create": {
    topic: "session.create",
    id: "1",
    payload: { cwd: "/home/user/site", title: "Logo work" },
  },
  "session-create-defaults": { topic: "session.create", id: "1", payload: {} },
  "session-create-agent": {
    topic: "session.create",
    id: "1",
    payload: { cwd: "/home/user/site", agent: "support" },
  },
  "session-info-agent": {
    topic: "session.info",
    id: "1",
    payload: {
      id: session,
      cwd: "/home/user/site",
      createdAt: 1760565600000,
      lastActivity: 1760565600000,
      lastSeq: 4,
      state: "idle",
      queued: 0,
      harness: "claude",
      approvals: "auto",
      agent: "support",
    },
  },
  "agents-list": { topic: "agents.list", id: "12", payload: { session } },
  "agents-list-result": {
    topic: "agents.list_result",
    id: "12",
    payload: {
      agents: [
        {
          name: "support",
          description: "Answers support chats for the user.",
          source: "project",
          harness: "claude",
          model: "sonnet",
          effort: "low",
          approvals: "auto",
          frontmatter: {
            name: "support",
            description: "Answers support chats for the user.",
            harness: "claude",
            model: "sonnet",
            effort: "low",
            approvals: "auto",
            sites: ["*.example.com", "help.example.org"],
            "always-ask": "true",
          },
        },
      ],
    },
  },
  "session-info": {
    topic: "session.info",
    id: "1",
    payload: {
      id: session,
      title: "Logo work",
      cwd: "/home/user/site",
      createdAt: 1760565600000,
      lastActivity: 1760565600000,
      lastSeq: 0,
      state: "idle",
      queued: 0,
    },
  },
  "session-list": { topic: "session.list", id: "2" },
  "session-list-result": {
    topic: "session.list_result",
    id: "2",
    payload: {
      sessions: [
        {
          id: session,
          cwd: "/home/user/site",
          createdAt: 1760565600000,
          lastActivity: 1760565712345,
          lastSeq: 17,
          state: "running",
          queued: 1,
        },
      ],
    },
  },
  "session-commands": { topic: "session.commands", id: "6", payload: { session } },
  "session-commands-result": {
    topic: "session.commands_result",
    id: "6",
    payload: {
      commands: [
        { name: "clear", description: "Clear the agent's context, keep the chat" },
        { name: "model", description: "Show or set the model", hint: "[harness] [model]" },
        {
          name: "claude",
          description: "Give a task to Claude Code",
          hint: "<task>",
          required: true,
        },
        {
          name: "review",
          description: "Review the changes",
          hint: "branch or PR",
          harness: "claude",
        },
      ],
    },
  },
  "session-settings": { topic: "session.settings", id: "6", payload: { session } },
  "session-settings-result": {
    topic: "session.settings_result",
    id: "6",
    payload: {
      harnesses: [
        {
          name: "pi",
          title: "pi",
          current: true,
          options: [
            {
              category: "model",
              current: "anthropic/claude-sonnet-4-5",
              values: [
                { value: "anthropic/claude-sonnet-4-5", name: "Claude Sonnet 4.5" },
                { value: "anthropic/claude-opus-4-1", name: "Claude Opus 4.1" },
              ],
            },
            {
              category: "thought_level",
              current: "medium",
              values: [
                { value: "low", name: "Low", description: "Quick answers" },
                { value: "medium", name: "Medium" },
                { value: "high", name: "High", description: "Thinks longer" },
              ],
            },
          ],
        },
        {
          name: "claude",
          title: "Claude Code",
          current: false,
          options: [],
          error: "Starting claude failed: spawn claude ENOENT",
        },
      ],
    },
  },
  "session-subscribe": {
    topic: "session.subscribe",
    id: "5",
    payload: { session, fromSeq: 1 },
  },
  "session-subscribed": {
    topic: "session.subscribed",
    id: "5",
    payload: {
      session: {
        id: session,
        cwd: "/home/user/site",
        createdAt: 1760565600000,
        lastActivity: 1760565712345,
        lastSeq: 17,
        state: "idle",
        queued: 0,
      },
      replayedThrough: 17,
    },
  },
  "session-unsubscribe": { topic: "session.unsubscribe", id: "6", payload: { session } },
  "session-cancel": { topic: "session.cancel", id: "7", payload: { session } },
  "session-input": {
    topic: "session.input",
    id: "8",
    payload: { session, app: "cli", text: "Create hello.txt" },
  },
  "app-presence": {
    topic: "app.presence",
    id: "9",
    payload: {
      app: "browser",
      kind: "app",
      title: "Browser",
      open: true,
      context: { url: "https://example.com" },
      mcp: { url: "http://127.0.0.1:7841/mcp", headers: { authorization: "Bearer t0k3n" } },
      launch: { command: ["browser", "--new-window"], cwd: "/home/user" },
    },
  },
  "app-presence-closing": {
    topic: "app.presence",
    payload: { app: "lsp", kind: "service", open: false },
  },
  "harnesses-list": { topic: "harnesses.list", id: "11" },
  "harnesses-list-result": {
    topic: "harnesses.list_result",
    id: "11",
    payload: {
      harnesses: [
        {
          name: "neo",
          title: "Neo",
          own: true,
          installed: true,
          signedIn: true,
          tools: [{ id: "own", current: true, startTokens: 2600 }],
        },
        {
          name: "claude",
          title: "Claude Code",
          own: false,
          installed: true,
          signedIn: false,
          tools: [
            { id: "own", current: true, startTokens: 17412, measured: true },
            { id: "neo", current: false },
          ],
        },
      ],
    },
  },
  "connectors-list": { topic: "connectors.list", id: "10" },
  "connectors-list-result": {
    topic: "connectors.list_result",
    id: "10",
    payload: {
      connectors: [
        {
          app: "browser",
          kind: "app",
          title: "Browser",
          connected: true,
          v: 2,
          tools: [
            { name: "browser.download", description: "Download a URL into the asset store." },
          ],
        },
        {
          app: "photo-editor",
          kind: "app",
          connected: false,
          v: 3,
          tools: [],
          error: "connection refused",
        },
      ],
    },
  },
  "session-input-images": {
    topic: "session.input",
    id: "11",
    payload: { session, app: "overlay", text: "What is this?", images: ["/tmp/shot-1.png"] },
  },
  "agent-focus": {
    topic: "agent.focus",
    payload: { session, app: "pad", from: "overlay", reason: "user" },
  },
  "agent-focus-nowhere": { topic: "agent.focus", payload: { session, reason: "initial" } },
  "agent-move": { topic: "agent.move", id: "12", payload: { app: "pad" } },
  "agent-move-home-new-session": { topic: "agent.move", id: "13", payload: { session } },
  "session-changed": {
    topic: "session.changed",
    payload: {
      id: "s_7k2m9x4q1p8r3t5w6y0z",
      title: "Crop the logo",
      cwd: "/home/user/site",
      createdAt: 1760565600000,
      lastActivity: 1760565660000,
      lastSeq: 42,
      state: "running",
      queued: 0,
      preview: "Cropped it to 512×512 and added it to the header.",
      added: 12,
      removed: 3,
    },
  },
  "session-removed": { topic: "session.removed", payload: { id: "s_7k2m9x4q1p8r3t5w6y0z" } },
  "connectors-changed": {
    topic: "connectors.changed",
    payload: {
      connectors: [
        {
          app: "overlay",
          kind: "app",
          title: "Desktop overlay",
          connected: true,
          home: true,
          pid: 4711,
          context: { monitor: "DP-1" },
          v: 4,
          tools: [{ name: "overlay.point", description: "Point at something on screen." }],
        },
      ],
    },
  },
  "app-presence-home": {
    topic: "app.presence",
    id: "14",
    payload: { app: "overlay", kind: "app", open: true, home: true, pid: 4711 },
  },
  "event-user-message": {
    topic: "session.events",
    payload: {
      session,
      seq: 1,
      ts: 1760565600100,
      event: { type: "user_message", app: "cli", text: "Create hello.txt" },
    },
  },
  "event-user-message-images": {
    topic: "session.events",
    payload: {
      session,
      seq: 12,
      ts: 1760565601100,
      event: { type: "user_message", app: "overlay", text: "This?", images: ["/tmp/shot-1.png"] },
    },
  },
  "event-agent-thought-chunk": {
    topic: "session.events",
    payload: {
      session,
      seq: 2,
      ts: 1760565600200,
      event: { type: "agent_thought_chunk", messageId: "m1", text: "The user wants a file." },
    },
  },
  "event-agent-message-chunk": {
    topic: "session.events",
    payload: {
      session,
      seq: 3,
      ts: 1760565600300,
      event: { type: "agent_message_chunk", messageId: "m1", text: "Creating it now." },
    },
  },
  "event-guest-message-chunk": {
    topic: "session.events",
    payload: {
      session,
      seq: 3,
      ts: 1760565600300,
      event: { type: "agent_message_chunk", messageId: "g1", text: "Fixed it.", agent: "claude" },
    },
  },
  "event-tool-result": {
    topic: "session.events",
    payload: {
      session,
      seq: 6,
      ts: 1760565600600,
      event: {
        type: "tool_result",
        ref: "a1f3",
        tool: "photo-editor.crop",
        rawOutput: { width: 200, height: 100 },
      },
    },
  },
  "event-guest-turn": {
    topic: "session.events",
    payload: {
      session,
      seq: 9,
      ts: 1760565600900,
      event: {
        type: "guest_turn",
        agent: "claude",
        task: "fix the failing test",
        result: "Fixed: the parser skipped the last line.",
        stopReason: "end_turn",
      },
    },
  },
  "event-permission-request": {
    topic: "session.events",
    payload: {
      session,
      seq: 7,
      ts: 1760565600700,
      event: {
        type: "permission_request",
        id: "p1",
        agent: "claude",
        title: "Edit src/parse.ts",
        toolCallId: "claude:toolu_1",
        kind: "edit",
        content: [
          {
            type: "diff",
            path: "/home/user/site/src/parse.ts",
            oldText: "const n = 1;\n",
            newText: "const n = 2;\n",
          },
        ],
        options: [
          { id: "allow", name: "Allow", kind: "allow_once" },
          { id: "reject", name: "Reject", kind: "reject_once" },
        ],
      },
    },
  },
  "event-permission-request-delegate": {
    topic: "session.events",
    payload: {
      session,
      seq: 6,
      ts: 1760565600650,
      event: {
        type: "permission_request",
        id: "p2",
        agent: "claude",
        title: "Start a subagent?",
        details: [
          { key: "Harness", value: "neo" },
          { key: "Model", value: "deepseek/deepseek-v4-flash" },
          { key: "Effort", value: "medium" },
          {
            key: "Directory",
            value: "~/site/.worktrees/fix-login (new worktree, branch fix-login)",
          },
        ],
        content: [{ type: "text", text: "Fix the failing login test and run neo." }],
        options: [
          { id: "allow", name: "Start neo", kind: "allow_once" },
          { id: "reject", name: "Reject", kind: "reject_once" },
        ],
      },
    },
  },
  "event-permission-resolved": {
    topic: "session.events",
    payload: {
      session,
      seq: 8,
      ts: 1760565600800,
      event: {
        type: "permission_resolved",
        id: "p1",
        option: "allow",
        note: "use tabs instead",
        by: "code-editor",
      },
    },
  },
  "event-user-note": {
    topic: "session.events",
    payload: {
      session,
      seq: 13,
      ts: 1760565601150,
      event: {
        type: "user_note",
        note: "use tabs instead",
        about: "claude asks: Edit src/parse.ts: Allow",
      },
    },
  },
  "event-show-dont-tell": {
    topic: "session.events",
    payload: {
      session,
      seq: 14,
      ts: 1760565601200,
      event: {
        type: "show_dont_tell",
        on: true,
        library: "You can show UI by writing a ```neoui block…",
      },
    },
  },
  "event-notice": {
    topic: "session.events",
    payload: {
      session,
      seq: 16,
      ts: 1760565601400,
      event: { type: "notice", text: "Logged in to deepseek (API key)." },
    },
  },
  "event-commands-available": {
    topic: "session.events",
    payload: {
      session,
      seq: 3,
      ts: 1760565600500,
      event: {
        type: "commands_available",
        harness: "claude",
        commands: [
          { name: "review", description: "Review the current changes", hint: "branch or PR" },
          { name: "compact" },
        ],
      },
    },
  },
  "event-todos": {
    topic: "session.events",
    payload: {
      session,
      seq: 17,
      ts: 1760565601500,
      event: {
        type: "todos",
        items: [
          { id: "t1", text: "Make the header sticky", done: true, by: "user" },
          { id: "t2", text: "Check the login form on mobile", done: false, by: "claude" },
        ],
        by: "claude",
      },
    },
  },
  "event-subagent-started": {
    topic: "session.events",
    payload: {
      session,
      seq: 14,
      ts: 1760565601200,
      event: {
        type: "subagent_started",
        id: "d_1a2b3c4d",
        agent: "claude",
        task: "Fix the failing login test",
        model: "sonnet",
        cwd: "/home/user/site/.worktrees/fix-login",
        child: "s_0123456789",
        background: true,
      },
    },
  },
  "event-subagent-ended": {
    topic: "session.events",
    payload: {
      session,
      seq: 15,
      ts: 1760565601300,
      event: { type: "subagent_ended", id: "d_1a2b3c4d", stopReason: "end_turn" },
    },
  },
  "event-agent-message": {
    topic: "session.events",
    payload: {
      session,
      seq: 16,
      ts: 1760565601350,
      event: {
        type: "agent_message",
        from: "main",
        to: "d_1a2b3c4d",
        toAgent: "claude",
        text: "Also run the e2e tests before you finish.",
      },
    },
  },
  "event-edits-reverted": {
    topic: "session.events",
    payload: {
      session,
      seq: 12,
      ts: 1760565601100,
      event: {
        type: "edits_reverted",
        paths: ["/home/user/site/src/parse.ts"],
        skipped: ["/home/user/site/notes.md"],
      },
    },
  },
  "event-context-cleared": {
    topic: "session.events",
    payload: {
      session,
      seq: 13,
      ts: 1760565601200,
      event: { type: "context_cleared" },
    },
  },
  "event-surface-opened": {
    topic: "session.events",
    payload: {
      session,
      seq: 14,
      ts: 1760565601300,
      event: {
        type: "surface_opened",
        name: "training",
        place: "bottom",
        title: "Training",
        source:
          '<Query id="run" hx-get="train.status" hx-trigger="load, every 2s" default={{ step: 0, steps: 1 }}/>\n<Progress value={run.step / run.steps} label="training"/>',
      },
    },
  },
  "event-surface-closed": {
    topic: "session.events",
    payload: {
      session,
      seq: 15,
      ts: 1760565601400,
      event: { type: "surface_closed", name: "training" },
    },
  },
  "event-setting-changed": {
    topic: "session.events",
    payload: {
      session,
      seq: 10,
      ts: 1760565601000,
      event: { type: "setting_changed", harness: "claude", option: "model", value: "sonnet" },
    },
  },
  "event-choice": {
    topic: "session.events",
    payload: {
      session,
      seq: 11,
      ts: 1760565601100,
      event: {
        type: "choice",
        id: "c1",
        title: "Claude Code model (now: opus)",
        options: [
          { id: "sonnet", name: "Sonnet 5.5", description: "Efficient for routine tasks" },
          { id: "haiku", name: "Haiku 5.5" },
        ],
      },
    },
  },
  "event-choice-made": {
    topic: "session.events",
    payload: {
      session,
      seq: 12,
      ts: 1760565601200,
      event: { type: "choice_made", id: "c1", option: "sonnet", by: "code-editor" },
    },
  },
  "event-plan": {
    topic: "session.events",
    payload: {
      session,
      seq: 13,
      ts: 1760565601300,
      event: {
        type: "plan",
        entries: [
          { content: "Read the parser", status: "completed" },
          { content: "Fix the off-by-one", status: "in_progress", priority: "high" },
          { content: "Run the tests", status: "pending", priority: "medium" },
        ],
      },
    },
  },
  "event-guest-plan": {
    topic: "session.events",
    payload: {
      session,
      seq: 14,
      ts: 1760565601400,
      event: {
        type: "plan",
        agent: "claude",
        entries: [{ content: "Fix the failing test", status: "pending", priority: "high" }],
      },
    },
  },
  "event-usage": {
    topic: "session.events",
    payload: {
      session,
      seq: 15,
      ts: 1760565601500,
      event: {
        type: "usage",
        contextUsed: 21109,
        contextSize: 1000000,
        cost: 0.0421,
        inputTokens: 52000,
        outputTokens: 1800,
      },
    },
  },
  "event-guest-usage": {
    topic: "session.events",
    payload: {
      session,
      seq: 16,
      ts: 1760565601600,
      event: { type: "usage", agent: "claude", contextUsed: 8200, contextSize: 200000 },
    },
  },
  "event-tool-call": {
    topic: "session.events",
    payload: {
      session,
      seq: 4,
      ts: 1760565600400,
      event: {
        type: "tool_call",
        toolCallId: "call_1",
        tool: "write",
        title: "write hello.txt",
        kind: "edit",
        status: "pending",
        rawInput: { path: "hello.txt", content: "hi\n" },
      },
    },
  },
  "event-tool-call-update": {
    topic: "session.events",
    payload: {
      session,
      seq: 5,
      ts: 1760565600500,
      event: {
        type: "tool_call_update",
        toolCallId: "call_1",
        status: "completed",
        content: [
          { type: "text", text: "Wrote 3 bytes to hello.txt" },
          { type: "diff", path: "/home/user/site/hello.txt", newText: "hi\n" },
        ],
        rawOutput: { bytes: 3 },
      },
    },
  },
  "event-tool-call-update-minimal": {
    topic: "session.events",
    payload: {
      session,
      seq: 6,
      ts: 1760565600550,
      event: { type: "tool_call_update", toolCallId: "call_1", status: "in_progress" },
    },
  },
  "event-turn-ended": {
    topic: "session.events",
    payload: {
      session,
      seq: 7,
      ts: 1760565600600,
      event: { type: "turn_ended", stopReason: "error", error: "rate limited" },
    },
  },
  "event-app-connected": {
    topic: "session.events",
    payload: {
      session,
      seq: 8,
      ts: 1760565600700,
      event: {
        type: "app_connected",
        app: "lsp",
        kind: "service",
        v: 1,
        tools: ["diagnostics", "definition", "references", "rename"],
        description: "Language servers: diagnostics and navigation for Go, TypeScript and Rust.",
      },
    },
  },
  "event-app-disconnected": {
    topic: "session.events",
    payload: {
      session,
      seq: 9,
      ts: 1760565600800,
      event: { type: "app_disconnected", app: "photo-editor" },
    },
  },
  "event-focus-changed": {
    topic: "session.events",
    payload: {
      session,
      seq: 10,
      ts: 1760565600900,
      event: { type: "focus_changed", app: "code-editor", context: { project: "~/site" } },
    },
  },
  "event-harness-message": {
    topic: "session.events",
    payload: {
      session,
      seq: 11,
      ts: 1760565601000,
      event: {
        type: "harness_message",
        harness: "neo",
        message: { role: "user", content: "Create hello.txt", timestamp: 1760565600100 },
      },
    },
  },
  "secret-request": {
    topic: "secret.request",
    payload: { id: "s1", session, title: "DeepSeek API key", placeholder: "sk-…" },
  },
  "secret-request-minimal": {
    topic: "secret.request",
    payload: { id: "s2", session, title: "Login code" },
  },
  "secret-answer": { topic: "secret.answer", payload: { id: "s1", value: "sk-example" } },
  "secret-answer-cancelled": { topic: "secret.answer", payload: { id: "s1" } },
  "asset-put": {
    topic: "asset.put",
    id: "20",
    payload: { path: "/tmp/download/logo.png", name: "logo.png" },
  },
  "asset-put-data": {
    topic: "asset.put",
    id: "21",
    payload: { data: "iVBORw0KGgo=", name: "crop.png", mime: "image/png" },
  },
  "asset-get": { topic: "asset.get", id: "22", payload: { handle: "asset://img-7f3a91c2" } },
  "asset-fetch": {
    topic: "asset.fetch",
    id: "23",
    payload: { url: "https://example.com/hotel.jpg" },
  },
  "project-icon": {
    topic: "project.icon",
    id: "24",
    payload: { cwd: "/home/user/src/shop" },
  },
  "asset-info": {
    topic: "asset.info",
    id: "22",
    payload: {
      handle: "asset://img-7f3a91c2",
      path: "/home/user/.local/share/neo/assets/img-7f3a91c2.png",
      name: "logo.png",
      mime: "image/png",
      size: 48213,
      app: "browser",
      createdAt: 1760565600000,
    },
  },
  "file-changed": {
    topic: "file.changed",
    payload: { path: "/home/user/site/src/Header.tsx", app: "agent", session },
  },
  "file-changed-minimal": { topic: "file.changed", payload: { path: "/home/user/site/a.txt" } },
  "app-context": {
    topic: "app.context",
    id: "30",
    payload: {
      app: "code-editor",
      context: { file: "/home/user/site/src/Header.tsx", line: "40" },
    },
  },
  "app-ask": {
    topic: "app.ask",
    id: "31",
    payload: {
      app: "kit",
      session,
      title: "Click “Buy now”?",
      detail: "The agent wants to press this button on shop.example.com.",
      options: [
        { id: "allow", name: "Allow", kind: "allow_once" },
        { id: "deny", name: "Deny", kind: "reject_once" },
      ],
    },
  },
  "app-ask-minimal": {
    topic: "app.ask",
    id: "32",
    payload: {
      title: "Fill in the form?",
      options: [{ id: "ok", name: "OK", kind: "allow_once" }],
    },
  },
  "app-ask-result": { topic: "app.ask_result", id: "31", payload: { option: "allow" } },
  "app-ask-result-declined": { topic: "app.ask_result", id: "32", payload: {} },
  "app-ask-cancel": { topic: "app.ask_cancel", id: "33", payload: { ask: "31" } },
  "app-message": {
    topic: "app.message",
    id: "34",
    payload: {
      app: "kit",
      session,
      text: "The customer in the support chat replied: “It still doesn't load.”",
    },
  },
  "app-message-minimal": {
    topic: "app.message",
    id: "35",
    payload: { text: "The support chat has a new reply." },
  },
  "app-draft": {
    topic: "app.draft",
    id: "36",
    payload: { app: "nvim", session, text: "@src/lib/parse.ts:12-30" },
  },
  "app-draft-minimal": { topic: "app.draft", id: "37", payload: { text: "@README.md:4" } },
  "app-note": {
    topic: "app.note",
    id: "40",
    payload: {
      app: "nvim",
      session,
      text: "In nvim the user reverted your change to src/a.ts, lines 12-20: they are as before.",
    },
  },
  "app-call": {
    topic: "app.call",
    id: "38",
    payload: { app: "nvim", tool: "show", args: { path: "/home/me/site/src/a.ts", line: 12 } },
  },
  "app-call-minimal": { topic: "app.call", id: "39", payload: { app: "nvim", tool: "view" } },
  "app-call-result": {
    topic: "app.call_result",
    id: "38",
    payload: {
      text: '{"path":"/home/me/site/src/a.ts","line":12,"end_line":12}',
      structured: { path: "/home/me/site/src/a.ts", line: 12, end_line: 12 },
    },
  },
  "app-call-result-error": {
    topic: "app.call_result",
    id: "39",
    payload: { error: true, text: "nvim didn't answer in 10 s" },
  },
  "app-presence-phone": {
    topic: "app.presence",
    id: "40",
    payload: {
      app: "phone",
      kind: "app",
      title: "Neo",
      open: true,
      description: "Neo on the user's phone.",
      tools: [
        {
          name: "notify",
          description: "Puts up a notification on the user's phone.",
          inputSchema: {
            type: "object",
            properties: { title: { type: "string" }, text: { type: "string" } },
            required: ["title"],
          },
        },
      ],
      skills: [
        {
          name: "answering",
          description: "Answering a question on a small screen",
          text: "Keep the answer short.",
        },
      ],
    },
  },
  "app-tool-call": {
    topic: "app.tool_call",
    id: "t1",
    payload: { app: "phone", tool: "notify", args: { title: "Build is done" } },
  },
  "app-tool-result": {
    topic: "app.tool_result",
    id: "t1",
    payload: { text: "Notification shown." },
  },
  "session-draft": {
    topic: "session.draft",
    payload: { session, app: "nvim", text: "@src/lib/parse.ts:12-30" },
  },
  "event-app-message": {
    topic: "session.events",
    payload: {
      session,
      seq: 17,
      ts: 1760565601400,
      event: {
        type: "agent_message",
        from: "kit",
        to: "main",
        text: "The customer in the support chat replied: “It still doesn't load.”",
      },
    },
  },
  "event-app-reconnected": {
    topic: "session.events",
    payload: {
      session,
      seq: 30,
      ts: 1760565609000,
      event: {
        type: "app_connected",
        app: "lsp",
        kind: "service",
        v: 1,
        tools: [],
        reconnect: true,
      },
    },
  },
  "event-app-updated": {
    topic: "session.events",
    payload: {
      session,
      seq: 31,
      ts: 1760565610000,
      event: {
        type: "app_connected",
        app: "lsp",
        kind: "service",
        v: 2,
        tools: ["diagnostics", "definition", "references", "rename", "hover"],
        previous: 1,
        added: ["hover"],
      },
    },
  },
  "github-call": {
    topic: "github.call",
    id: "45",
    payload: {
      cwd: "/home/user/site",
      command: "issue",
      args: { repo: "acme/site", number: 12 },
    },
  },
  "github-result": {
    topic: "github.result",
    id: "45",
    payload: { value: { number: 12, title: "Header jumps on scroll", state: "open" } },
  },
  "terminal-open": {
    topic: "terminal.open",
    id: "40",
    payload: { cwd: "/home/user/site", cols: 80, rows: 24 },
  },
  "terminal-info": { topic: "terminal.info", id: "40", payload: terminal },
  "terminal-list": { topic: "terminal.list", id: "41" },
  "terminal-list-result": {
    topic: "terminal.list_result",
    id: "41",
    payload: { terminals: [terminal] },
  },
  "terminal-attach": { topic: "terminal.attach", id: "42", payload: { terminal: "t_3f9a2c" } },
  "terminal-attached": {
    topic: "terminal.attached",
    id: "42",
    payload: { terminal, scrollback: "JCBscwpSRUFETUUubWQK" },
  },
  "terminal-detach": { topic: "terminal.detach", id: "43", payload: { terminal: "t_3f9a2c" } },
  "terminal-input": { topic: "terminal.input", payload: { terminal: "t_3f9a2c", data: "ls\r" } },
  "terminal-resize": {
    topic: "terminal.resize",
    payload: { terminal: "t_3f9a2c", cols: 48, rows: 30 },
  },
  "terminal-close": { topic: "terminal.close", id: "44", payload: { terminal: "t_3f9a2c" } },
  "terminal-output": {
    topic: "terminal.output",
    payload: { terminal: "t_3f9a2c", data: "UkVBRE1FLm1kCg==" },
  },
  "terminal-exited": { topic: "terminal.exited", payload: { terminal: "t_3f9a2c", code: 0 } },
  "view-diff": {
    topic: "view.diff",
    id: "46",
    payload: { session, ref: "c-7", path: "/home/user/site/src/header.css" },
  },
  "view-diff-result": {
    topic: "view.diff_result",
    id: "46",
    payload: {
      session,
      ref: "c-7",
      path: "/home/user/site/src/header.css",
      lines: [
        { kind: "hunk", text: "@@ -1,3 +1,3 @@" },
        { kind: "context", text: ".header {", old: 1, new: 1 },
        { kind: "remove", text: "  position: fixed;", old: 2 },
        { kind: "add", text: "  position: sticky;", new: 2 },
        { kind: "context", text: "}", old: 3, new: 3 },
      ],
    },
  },
};

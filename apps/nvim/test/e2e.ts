// End to end: a test daemon on a real socket, a real headless nvim with the plugin and the real
// neo-nvim helper (the debug build), and term played by an in-process client.
//
//   cargo build -p neo-nvim && bun run apps/nvim/test/e2e.ts
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import type { RequestPermission } from "../../../protocol/src/agent.ts";
import { createEchoAgent } from "../../../daemon/src/echo-agent.ts";
import { startTestDaemon } from "../../../daemon/src/testing.ts";

// The echo agent, keeping the hook the daemon gives it to ask before it edits: the test asks
// as the agent's edit tool does.
const echo = createEchoAgent();
const hooks = new Map<string, RequestPermission>();
const agent = {
  ...echo,
  newSession: (params: Parameters<typeof echo.newSession>[0]) => {
    // By folder: the agent's own session id isn't the daemon's.
    if (params.requestPermission) hooks.set(params.cwd, params.requestPermission);
    return echo.newSession(params);
  },
  loadSession: (params: Parameters<typeof echo.loadSession>[0]) => {
    if (params.requestPermission) hooks.set(params.cwd, params.requestPermission);
    return echo.loadSession(params);
  },
};

const repo = resolve(import.meta.dir, "../../..");
const daemon = await startTestDaemon({
  agent,
  log: {
    info: () => {},
    warn: (m) => console.log("daemon warn:", m),
    error: (m) => console.log("daemon error:", m),
  },
});
const base = mkdtempSync(join(tmpdir(), "neo-nvim-e2e-"));
const work = join(base, "work");
mkdirSync(work);
const lines = (tag: string) =>
  Array.from({ length: 60 }, (_, i) => `const ${tag}${i + 1} = ${i + 1};`).join("\n") + "\n";
writeFileSync(join(work, "a.ts"), lines("a"));
writeFileSync(join(work, "b.ts"), lines("b"));

const session = daemon.sessions.create({ cwd: work }).id;
// The agent is in a session in another folder: code from nvim still goes to the one in its own.
const elsewhere = join(base, "elsewhere");
mkdirSync(elsewhere);
daemon.focus.move({ session: daemon.sessions.create({ cwd: elsewhere }).id }, "user");

// term
const got: any[] = [];
const term = daemon.hub.connect({ send: (f) => got.push(JSON.parse(f)) });
term.receive(JSON.stringify({ topic: "bus.hello", payload: { protocol: 1, client: "terminal" } }));

// nvim
const sock = join(base, "nvim.sock");
const init = join(base, "init.lua");
writeFileSync(
  init,
  `vim.opt.rtp:prepend("${repo}/apps/nvim")
vim.o.swapfile = false
require("neo").setup({ cmd = { "${repo}/target/debug/neo-nvim" }, chat = { cmd = { "cat" } } })
_G.notes = {}
vim.notify = function(msg, level) table.insert(_G.notes, msg) end
`,
);
const env = {
  ...process.env,
  NEO_SOCKET: daemon.env.NEO_SOCKET,
  XDG_CONFIG_HOME: join(base, "cfg"),
  XDG_DATA_HOME: join(base, "data"),
  XDG_STATE_HOME: join(base, "state"),
};
const nvim = Bun.spawn(["nvim", "--headless", "--listen", sock, "-u", init, "-i", "NONE", "a.ts"], {
  cwd: work,
  env,
  stdout: "ignore",
  stderr: "pipe",
});

const lua = (code: string): string => {
  const r = Bun.spawnSync(
    ["nvim", "--server", sock, "--remote-expr", `luaeval("${code.replaceAll('"', '\\"')}")`],
    { env },
  );
  return r.stdout.toString().trim();
};
const until = async (what: string, done: () => boolean) => {
  for (let i = 0; i < 300; i++) {
    if (done()) return;
    await Bun.sleep(20);
  }
  throw new Error(`timed out: ${what}`);
};
const call = async (name: string, args: unknown) => {
  const r = await daemon.gateway.call("tools_call", { name, args }, undefined, {
    session,
    text: true,
  });
  return r.content.map((p: any) => p.text ?? "").join("\n");
};
const check = (what: string, ok: boolean, detail = "") => {
  console.log(`${ok ? "ok  " : "FAIL"} ${what}${ok ? "" : `: ${detail}`}`);
  if (!ok) process.exitCode = 1;
};

try {
  await until("nvim registered with its tools", () =>
    daemon.connectors.snapshot().some((c) => c.app === "nvim" && c.tools.length >= 5),
  );
  const app = daemon.connectors.snapshot().find((c) => c.app === "nvim")!;
  check(
    "nvim registers as an app with its tools and its skill",
    ["show", "locations", "view", "diagnostics", "clear_diagnostics"].every((t) =>
      app.tools.includes(t),
    ) && app.skills?.length === 1,
    JSON.stringify(app),
  );

  // nvim → term: the selection into the draft
  lua(`require("neo").send(3, 5, "why?")`);
  await until("draft", () => got.some((e) => e.topic === "session.draft"));
  const draft = got.find((e) => e.topic === "session.draft").payload;
  check(
    "`:Neo` puts @a.ts:3-5 into the draft of the session in its folder, not the agent's",
    draft.text === "@a.ts:3-5 why?" && draft.app === "nvim" && draft.session === session,
    JSON.stringify(draft),
  );

  // agent → nvim: show
  const shown = await call("nvim.show", { path: "b.ts", line: 40, end_line: 42, note: "the loop" });
  const where = lua(`vim.fn.expand("%:t") .. ":" .. vim.fn.line(".")`);
  check(
    "show opens b.ts at line 40 in the current window",
    where === "b.ts:40",
    `${where} / ${shown}`,
  );
  const marks = lua(
    `#vim.api.nvim_buf_get_extmarks(0, vim.api.nvim_create_namespace("neo"), 0, -1, {})`,
  );
  check("show highlights 3 lines and adds the note", marks === "4", marks);

  // view
  const raw = await call("nvim.view", {});
  const view = JSON.parse(raw.split("\n")[0]);
  check(
    "view says the file, the cursor and what is in sight",
    view.file.endsWith("/b.ts") &&
      view.line === 40 &&
      view.visible.top <= 40 &&
      view.unsaved === false,
    JSON.stringify(view),
  );

  // locations
  const locs = await call("nvim.locations", {
    title: "uses",
    items: [
      { path: "a.ts", line: 1, text: "def" },
      { path: "b.ts", line: 2 },
    ],
  });
  const qf = lua(
    `#vim.fn.getqflist() .. " " .. vim.fn.getqflist({title=1}).title .. " " .. vim.fn.expand("%:t")`,
  );
  check(
    "locations fills the quickfix list, the code window keeping focus",
    qf === "2 uses b.ts",
    `${qf} / ${locs}`,
  );

  // unsaved edits survive a show
  lua(`vim.api.nvim_buf_set_lines(0, 0, 1, false, {"// mine"})`);
  await call("nvim.show", { path: "a.ts", line: 10 });
  const kept = lua(
    `vim.api.nvim_buf_get_lines(vim.fn.bufnr("b.ts"), 0, 1, false)[1] .. " " .. tostring(vim.bo[vim.fn.bufnr("b.ts")].modified)`,
  );
  check("show keeps the unsaved change in the buffer it left", kept === "// mine true", kept);

  // the agent edits a.ts (unmodified in nvim): reloaded
  writeFileSync(join(work, "a.ts"), "// agent\n" + lines("a"));
  daemon.hub.fileChanged({ path: join(work, "a.ts"), app: "agent", session });
  await until(
    "reload",
    () => lua(`vim.api.nvim_buf_get_lines(vim.fn.bufnr("a.ts"), 0, 1, false)[1]`) === "// agent",
  );
  check("an agent's edit to an open file reloads it", true);

  // the agent edits b.ts (unsaved changes in nvim): kept, warned
  writeFileSync(join(work, "b.ts"), "// agent\n" + lines("b"));
  daemon.hub.fileChanged({ path: join(work, "b.ts"), app: "agent", session });
  await until("warning", () => lua(`#_G.notes`) !== "0");
  const b = lua(`vim.api.nvim_buf_get_lines(vim.fn.bufnr("b.ts"), 0, 1, false)[1]`);
  check(
    "an agent's edit to a file with unsaved changes keeps them and warns",
    b === "// mine" && lua(`_G.notes[1]`).includes("unsaved"),
    `${b} / ${lua(`_G.notes[1]`)}`,
  );

  // the user saves: everyone hears it
  lua(`vim.cmd("buffer a.ts | write")`);
  const saved = () => got.findLast((e) => e.topic === "file.changed" && e.payload.app !== "agent");
  await until("file.changed", () => saved() !== undefined);
  const fc = saved().payload;
  check(
    "saving in nvim announces file.changed from nvim",
    fc.app === "nvim" && fc.path.endsWith("/a.ts"),
    JSON.stringify(fc),
  );
  check(
    "the file on disk is what was saved",
    readFileSync(join(work, "a.ts"), "utf8").startsWith("// agent"),
  );

  // :Neo on a line with a diagnostic sends it too
  const run = (body: string) => lua(`(function() ${body} end)()`);
  run(`vim.cmd("buffer a.ts")
    vim.diagnostic.set(vim.api.nvim_create_namespace("t"), 0, {{ lnum = 1, col = 0,
      message = "Cannot find name 'x'.", severity = 1, source = "ts", code = 2304 }})
    require("neo").send(2, 2)`);
  await until("second draft", () => got.filter((e) => e.topic === "session.draft").length === 2);
  const withDiagnostic = got.filter((e) => e.topic === "session.draft")[1].payload.text;
  check(
    "`:Neo` on a line with a diagnostic sends the diagnostic",
    withDiagnostic === "@a.ts:2\n2: error ts2304: Cannot find name 'x'.",
    JSON.stringify(withDiagnostic),
  );

  // review: the agent's new first line of a.ts is a change to review; reverting it puts the
  // file back and tells the agent at its next turn
  const pending = () => lua(`tostring(require("neo.review").pending(vim.fn.bufnr("a.ts")))`);
  check("the agent's edit shows as a change to review", pending() === "true", pending());
  const reverted = run(`vim.cmd("buffer a.ts")
    vim.api.nvim_win_set_cursor(0, { 1, 0 })
    local ok, err = pcall(require("neo.review").revert)
    return ok and "" or tostring(err)`);
  if (reverted !== "") console.log("revert:", reverted);
  await until("note", () => daemon.store.read(session).some((r) => r.event.type === "user_note"));
  const note: any = daemon.store.read(session).find((r) => r.event.type === "user_note")!.event;
  check(
    "reverting it puts the lines back on disk and tells the agent (app.note)",
    readFileSync(join(work, "a.ts"), "utf8") === lines("a") &&
      pending() === "false" &&
      note.about === "nvim" &&
      note.note.includes("a.ts (line 1)"),
    JSON.stringify(note),
  );
  // a change kept stays, and is reviewed
  writeFileSync(join(work, "a.ts"), lines("a").replace("const a30 = 30;", "const a30 = 300;"));
  daemon.hub.fileChanged({ path: join(work, "a.ts"), app: "agent", session });
  await until("second review", () => pending() === "true");
  run(`vim.api.nvim_win_set_cursor(0, { 30, 0 })
    require("neo.review").keep()`);
  check(
    "keeping it leaves the file as the agent wrote it",
    pending() === "false" && readFileSync(join(work, "a.ts"), "utf8").includes("a30 = 300"),
  );

  // the shared watcher: a session nobody wrote in is left to the daemon to drop; once something
  // is said in it nvim watches it (follow mode or not), and a pin moves the watch
  const watching = (id: string): boolean => (daemon.hub as any).isFollowed(id);
  check("nvim doesn't hold on to a session nobody wrote in", !watching(session));
  daemon.sessions.input(session, "terminal", "hello");
  await daemon.sessions.idle(session);
  await until("the session watched", () => watching(session));
  check("once something is said in the session of nvim's folder, nvim watches it", true);
  const pinnedDir = join(base, "pinned");
  mkdirSync(pinnedDir);
  const pinned = daemon.sessions.create({ cwd: pinnedDir }).id;
  daemon.sessions.input(pinned, "terminal", "hi there");
  await daemon.sessions.idle(pinned);
  lua(`require("neo").write({ type = "pin", session = "${pinned}" })`);
  await until("the pinned session watched", () => watching(pinned) && !watching(session));
  lua(`require("neo").write({ type = "pin" })`);
  await until("back to the folder's session", () => watching(session) && !watching(pinned));
  check("pinning a session moves the watch to it, and unpinning moves it back", true);
  daemon.sessions.remove(pinned);

  // approvals: the agent's edit waits for the user, and nvim answers
  const askToEdit: RequestPermission = (request, signal) => hooks.get(work)!(request, signal);
  const diskA = () => readFileSync(join(work, "a.ts"), "utf8");
  const waitingCount = () => lua(`require("neo.approvals").count()`);
  const proposed = () =>
    lua(
      `#vim.api.nvim_buf_get_extmarks(vim.fn.bufnr("a.ts"), vim.api.nvim_create_namespace("neo-approvals"), 0, -1, {})`,
    );
  const noteCount = () => Number(lua(`#_G.notes`));
  const lastResolved = (): any =>
    daemon.store.read(session).findLast((r) => r.event.type === "permission_resolved")?.event;
  const diffOf = (from: string, to: string) => ({
    type: "diff" as const,
    path: join(work, "a.ts"),
    oldText: from,
    newText: to,
  });
  run(`vim.cmd("buffer a.ts")`);
  await daemon.commands.run(session, "/approvals ask");
  const oldA = diskA();
  const newA = oldA.replace("const a5 = 5;", "const a5 = 55;\nconst a5b = 56;");
  const notesBefore = noteCount();
  const allowed = askToEdit({
    title: "edit a.ts",
    kind: "edit",
    toolCallId: "e2e-1",
    content: [diffOf(oldA, newA)],
  });
  await until("the edit waits in nvim", () => waitingCount() === "1");
  check("an edit waiting for the user tells nvim", noteCount() > notesBefore);
  check(
    "the proposed change shows in the buffer and nothing is written",
    Number(proposed()) > 0 && diskA() === oldA,
    `${proposed()} marks`,
  );
  run(`vim.cmd("buffer b.ts")`);
  run(`require("neo.approvals").jump()`);
  const jumped = lua(`vim.fn.expand("%:t") .. ":" .. vim.fn.line(".")`);
  check("the jump command goes to the change", jumped === "a.ts:5", jumped);
  run(`require("neo.approvals").allow()`);
  check(
    "allowing in nvim answers the daemon's question, as nvim",
    (await allowed).allowed === true &&
      lastResolved().option === "allow" &&
      lastResolved().by === "nvim",
    JSON.stringify(lastResolved()),
  );
  await until("the proposal gone", () => waitingCount() === "0" && proposed() === "0");
  // The tool writes the edit now: that was approved, so it isn't a change to review again.
  writeFileSync(join(work, "a.ts"), newA);
  daemon.hub.fileChanged({ path: join(work, "a.ts"), app: "agent", session });
  await until(
    "reload",
    () => lua(`vim.api.nvim_buf_get_lines(0, 4, 5, false)[1]`) === "const a5 = 55;",
  );
  check("an edit allowed in nvim isn't offered for review again", pending() === "false");

  const denied = askToEdit({
    title: "edit a.ts",
    kind: "edit",
    toolCallId: "e2e-2",
    content: [diffOf(newA, newA.replace("a5b = 56", "a5b = 57"))],
  });
  await until("the second edit waits", () => waitingCount() === "1");
  run(`require("neo.approvals").deny()`);
  check(
    "denying in nvim declines the edit",
    (await denied).allowed === false && lastResolved().option === "reject" && diskA() === newA,
    JSON.stringify(lastResolved()),
  );

  // term's card answers it just as well, and the proposal leaves the buffer
  const fromTerm = askToEdit({
    title: "edit a.ts",
    kind: "edit",
    toolCallId: "e2e-3",
    content: [diffOf(newA, newA.replace("a5b = 56", "a5b = 58"))],
  });
  await until("the third edit waits", () => waitingCount() === "1" && Number(proposed()) > 0);
  const request: any = daemon.store
    .read(session)
    .findLast((r) => r.event.type === "permission_request")!.event;
  await daemon.actions.run(
    {
      session,
      ref: `p-${request.id}`,
      action: "neo.permit",
      args: { id: request.id, option: "reject" },
    },
    "terminal",
  );
  await fromTerm;
  await until("the proposal gone", () => waitingCount() === "0" && proposed() === "0");
  check("an answer given in term takes the proposal out of nvim", true);

  // review mode: the edit is written, nvim shows it as changes to review and keeps or reverts
  await daemon.commands.run(session, "/approvals review");
  const askAfter = (id: string, from: string, to: string) =>
    askToEdit({
      title: "edit a.ts",
      kind: "edit",
      toolCallId: id,
      phase: "after",
      content: [diffOf(from, to)],
    });
  const written = newA.replace("a5b = 56", "a5b = 59");
  writeFileSync(join(work, "a.ts"), written);
  daemon.hub.fileChanged({ path: join(work, "a.ts"), app: "agent", session });
  await until("the written edit to review", () => pending() === "true");
  const reverted2 = askAfter("e2e-4", newA, written);
  await until("the written edit waits", () => waitingCount() === "1");
  run(`require("neo.approvals").deny()`);
  const answer = await reverted2;
  await until("the file back", () => diskA() === newA && pending() === "false");
  check(
    "denying a written edit in nvim puts the file back",
    answer.allowed === false && lastResolved().option === "revert",
    JSON.stringify(answer),
  );
  writeFileSync(join(work, "a.ts"), written);
  daemon.hub.fileChanged({ path: join(work, "a.ts"), app: "agent", session });
  await until("the edit to review again", () => pending() === "true");
  const kept2 = askAfter("e2e-5", newA, written);
  await until("the edit waits to be kept", () => waitingCount() === "1");
  run(`require("neo.approvals").allow()`);
  const keptAnswer = await kept2;
  await until("reviewed", () => pending() === "false");
  check(
    "allowing a written edit in nvim keeps it, and nothing is left to review",
    keptAnswer.allowed === true && lastResolved().option === "keep" && diskA() === written,
    JSON.stringify(lastResolved()),
  );
  await daemon.commands.run(session, "/approvals ask");
  // The file as it was, for what follows.
  writeFileSync(join(work, "a.ts"), oldA);
  daemon.hub.fileChanged({ path: join(work, "a.ts"), app: "agent", session });
  await until(
    "the file as before",
    () => lua(`vim.api.nvim_buf_get_lines(0, 4, 5, false)[1]`) === "const a5 = 5;",
  );
  run(`require("neo.review").keep_all()`);

  // :NeoAsk: the question goes to the session as the user's, the reply streams into a float
  const floats = () =>
    lua(`(function()
      local out = {}
      for _, w in ipairs(vim.api.nvim_list_wins()) do
        if vim.api.nvim_win_get_config(w).relative ~= "" then
          local b = vim.api.nvim_win_get_buf(w)
          table.insert(out, vim.bo[b].filetype .. ":" .. table.concat(vim.api.nvim_buf_get_lines(b, 0, -1, false), " "))
        end
      end
      return table.concat(out, " | ")
    end)()`);
  const closeFloat = () =>
    run(`local map = vim.fn.maparg("q", "n", false, true)
      if map.callback then map.callback() end`);
  const userMessages = () =>
    daemon.store
      .read(session)
      .map((r) => r.event)
      .filter((e) => e.type === "user_message" && e.app === "nvim") as any[];
  run(`require("neo.ask").ask("what is a1?")`);
  await until("the reply in a float", () => floats().includes("what is a1?"));
  await daemon.sessions.idle(session);
  check(
    "`:NeoAsk` sends the question as the user's and streams the reply into a markdown float",
    userMessages().at(-1)?.text === "what is a1?" &&
      floats().startsWith("markdown:") &&
      floats().includes("echo #"),
    floats(),
  );
  closeFloat();
  check("`q` closes the reply float", floats() === "", floats());
  run(`vim.cmd("buffer a.ts")
    require("neo.ask").ask("why?", { 3, 5 })`);
  await until("the second reply", () => floats().includes("why?"));
  await daemon.sessions.idle(session);
  check(
    "`:NeoAsk` on lines asks about them, the way `:Neo` mentions them",
    userMessages().at(-1)?.text === "@a.ts:3-5 why?",
    JSON.stringify(userMessages().at(-1)),
  );
  closeFloat();

  // the statusline: what the session in nvim's folder does, and the changes left to review
  const statusline = () => lua(`require("neo").statusline()`);
  await until("an idle session in the statusline", () => statusline().includes("idle"));
  daemon.sessions.input(session, "cli", "wait:800 a turn");
  await until("a running turn in the statusline", () => statusline().includes("running"));
  await until("the turn over in the statusline", () => statusline().includes("idle"));
  check("the statusline follows a turn of the session in nvim's folder: running, then idle", true);
  writeFileSync(
    join(work, "a.ts"),
    readFileSync(join(work, "a.ts"), "utf8").replace("const a10 = 10;", "const a10 = 100;"),
  );
  daemon.hub.fileChanged({ path: join(work, "a.ts"), app: "agent", session });
  await until("a change to review in the statusline", () => statusline().includes("1 to review"));
  run(`vim.api.nvim_win_set_cursor(0, { 10, 0 })
    require("neo.review").keep()`);
  await until("nothing left to review in the statusline", () => !statusline().includes("review"));
  check("the statusline counts the agent's changes left to review", true);

  // the session picker: this folder's session first; a pick is what nvim works with and what
  // term shows (the agent's focus moves with it)
  mkdirSync(join(base, "other"));
  const other = daemon.sessions.create({ cwd: join(base, "other") }).id;
  run(`vim.ui.select = function(items, opts, cb)
    _G.menu = { items = items, cb = cb, labels = vim.tbl_map(opts.format_item, items) }
  end
  _G.menu = nil
  require("neo.sessions").pick()`);
  await until("the session list", () => lua(`tostring(_G.menu ~= nil)`) === "true");
  const menu = () =>
    lua(
      `vim.json.encode(vim.tbl_map(function(s) return s.back and "back" or s.id end, _G.menu.items))`,
    );
  const choices: string[] = JSON.parse(menu());
  check(
    "the session list starts with the folder's session, and has no way back before a pick",
    choices[0] === session && choices.includes(other) && !choices.includes("back"),
    menu(),
  );
  const choose = (id: string) => {
    run(`local want = "${id}"
      for _, s in ipairs(_G.menu.items) do
        if (s.back and want == "back") or s.id == want then _G.menu.cb(s) end
      end
      _G.menu = nil`);
  };
  const drafts = () => got.filter((e) => e.topic === "session.draft");
  const draftsBefore = drafts().length;
  choose(other);
  await until("the agent in the picked session", () => daemon.focus.current().session === other);
  check(
    "picking a session moves the agent's focus to it, which term follows",
    got.some((e) => e.topic === "agent.focus" && e.payload.session === other),
  );
  lua(`require("neo").send(1, 1)`);
  await until("a draft for the picked session", () => drafts().length > draftsBefore);
  check(
    "`:Neo` sends to the picked session, not the folder's",
    drafts().at(-1).payload.session === other,
  );
  daemon.sessions.input(other, "cli", "wait:800 a turn");
  await until("the picked session running in the statusline", () =>
    statusline().includes("running"),
  );
  await until("the picked session idle in the statusline", () => statusline().includes("idle"));
  check("the statusline shows the picked session", true);
  run(`require("neo.sessions").pick()`);
  await until("the session list again", () => lua(`tostring(_G.menu ~= nil)`) === "true");
  check("the list offers the way back once a session is picked", menu().includes("back"), menu());
  choose("back");
  await until(
    "the agent back in the folder's session",
    () => daemon.focus.current().session === session,
  );
  const draftsPicked = drafts().length;
  lua(`require("neo").send(1, 1)`);
  await until("a draft for the folder's session", () => drafts().length > draftsPicked);
  check(
    "going back sends to the folder's session again",
    drafts().at(-1).payload.session === session,
  );

  // the agent's findings as diagnostics
  const mine = (path: string) =>
    lua(`vim.json.encode(vim.tbl_map(function(d) return d.lnum .. ":" .. d.severity .. ":" .. d.source .. ":" .. d.message end,
      vim.diagnostic.get(vim.fn.bufnr("${path}"), { namespace = vim.api.nvim_create_namespace("neo-diagnostics") })))`);
  await call("nvim.diagnostics", {
    path: "b.ts",
    items: [
      { line: 3, severity: "error", message: "off by one" },
      { line: 5, end_line: 6, col: 2, end_col: 8, severity: "hint", message: "rename" },
    ],
  });
  check(
    "the diagnostics tool sets findings as neo diagnostics in the file's buffer",
    mine("b.ts") === JSON.stringify(["2:1:neo:off by one", "4:4:neo:rename"]),
    mine("b.ts"),
  );
  await call("nvim.diagnostics", {
    path: "b.ts",
    add: true,
    items: [{ line: 9, severity: "warning", message: "unused" }],
  });
  check(
    "`add` keeps the findings already there",
    JSON.parse(mine("b.ts")).length === 3,
    mine("b.ts"),
  );
  await call("nvim.diagnostics", {
    path: "b.ts",
    items: [{ line: 1, severity: "info", message: "fresh" }],
  });
  check(
    "without `add` the new findings replace them",
    mine("b.ts") === JSON.stringify(["0:3:neo:fresh"]),
    mine("b.ts"),
  );
  const bad = await call("nvim.diagnostics", {
    path: "b.ts",
    items: [{ line: 1, severity: "fatal", message: "x" }],
  });
  check(
    "an unknown severity is an error and leaves the findings alone",
    bad.includes("severity") && JSON.parse(mine("b.ts")).length === 1,
    bad,
  );
  writeFileSync(join(work, "c.ts"), lines("c"));
  await call("nvim.diagnostics", {
    path: "c.ts",
    items: [{ line: 2, severity: "warning", message: "in a file not open" }],
  });
  check(
    "a file nvim hasn't open gets its findings too",
    JSON.parse(mine("c.ts")).length === 1,
    mine("c.ts"),
  );
  await call("nvim.clear_diagnostics", { path: "b.ts" });
  check(
    "clear_diagnostics with a path clears that file only",
    JSON.parse(mine("b.ts")).length === 0 && JSON.parse(mine("c.ts")).length === 1,
  );
  await call("nvim.clear_diagnostics", {});
  const others = lua(`#vim.diagnostic.get(vim.fn.bufnr("a.ts"))`);
  check(
    "clear_diagnostics without one clears them all, other sources' diagnostics stay",
    JSON.parse(mine("c.ts")).length === 0 && others === "1",
    others,
  );

  // follow mode: a window of its own shows each file the agent reads, the focus staying put
  run(`require("neo.follow").toggle()`);
  await until("following", () => lua(`table.concat(_G.notes, "|")`).includes("following"));
  daemon.store.append(session, {
    type: "tool_call",
    toolCallId: "r1",
    title: "read",
    kind: "read",
    status: "pending",
    rawInput: { path: "b.ts", offset: 20 },
  });
  const followed = () =>
    run(`for _, w in ipairs(vim.api.nvim_list_wins()) do
      if vim.wo[w].winbar:find("neo follows") then
        return vim.fn.fnamemodify(vim.api.nvim_buf_get_name(vim.api.nvim_win_get_buf(w)), ":t")
          .. ":" .. vim.api.nvim_win_get_cursor(w)[1]
          .. (w == vim.api.nvim_get_current_win() and " focused" or "")
      end
    end
    return ""`);
  await until("followed", () => followed().startsWith("b.ts:20"));
  check(
    "follow mode shows b.ts:20 beside the code, the focus staying put",
    followed() === "b.ts:20",
    followed(),
  );
  // (Left on: unfollowed, the daemon removes this session, which nobody wrote in.)

  // term opens a file in nvim (app.call), and no chat records it
  const before = daemon.store.read(session).length;
  term.receive(
    JSON.stringify({
      topic: "app.call",
      id: "open",
      payload: { app: "nvim", tool: "show", args: { path: join(work, "b.ts"), line: 7 } },
    }),
  );
  await until("app.call_result", () => got.some((e) => e.topic === "app.call_result"));
  const opened = lua(`vim.fn.expand("%:t") .. ":" .. vim.fn.line(".")`);
  check(
    "term's app.call shows b.ts:7 in nvim, recorded in no chat",
    opened === "b.ts:7" && daemon.store.read(session).length === before,
    opened,
  );

  // the chat beside the code (`cat` stands in for neo): one key into it and back
  const chatAt = () =>
    run(`local s = require("neo.chat").state()
      local cur = vim.api.nvim_get_current_buf()
      return (cur == s.buf and "chat" or vim.fn.expand("%:t"))
        .. (s.shown and " shown" or "") .. (s.running and " running" or "")`);
  run(`vim.cmd("only | buffer a.ts")
    require("neo.chat").toggle()`);
  await until("chat open", () => chatAt() === "chat shown running");
  check("the chat key opens the chat beside the code and focuses it", true);
  run(`require("neo.chat").toggle()`);
  check(
    "the same key goes back to the code, the chat staying",
    chatAt() === "a.ts shown running",
    chatAt(),
  );
  run(`require("neo.chat").hide()`);
  check("hiding the chat keeps it running", chatAt() === "a.ts running", chatAt());
  run(`require("neo").send(1, 1)`);
  await until("send focuses", () => chatAt() === "chat shown running");
  check("`:Neo` takes you to the chat when it runs here", true);
  run(`vim.fn.jobstop(vim.bo[require("neo.chat").state().buf].channel)`);
  await until("chat gone", () => !chatAt().includes("running"));
  check("quitting what runs in the chat closes it", !chatAt().includes("shown"), chatAt());

  // nvim quits: the app closes
  lua(`vim.schedule(function() vim.cmd("qa!") end)`);
  await until("closed", () => !daemon.connectors.snapshot().some((c) => c.app === "nvim"));
  check("quitting nvim disconnects the app", true);
} catch (err) {
  console.log("FAIL", String(err));
  console.log(
    JSON.stringify(
      daemon.connectors.snapshot().map((c) => ({
        app: c.app,
        connected: c.connected,
        tools: c.tools.map((t: any) => t.name),
      })),
    ),
  );
  console.log("notes:", lua(`table.concat(_G.notes, " | ")`));
  console.log(await new Response(nvim.stderr).text());
  process.exitCode = 1;
} finally {
  nvim.kill();
  await daemon.stop();
}

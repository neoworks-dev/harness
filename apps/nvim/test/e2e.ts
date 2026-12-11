// End to end: a test daemon on a real socket, a real headless nvim with the plugin and the real
// neo-nvim helper (the debug build), and term played by an in-process client.
//
//   cargo build -p neo-nvim && bun run apps/nvim/test/e2e.ts
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { startTestDaemon } from "../../../daemon/src/testing.ts";

const repo = resolve(import.meta.dir, "../../..");
const daemon = await startTestDaemon({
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
require("neo").setup({ cmd = { "${repo}/target/debug/neo-nvim" } })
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
    daemon.connectors.snapshot().some((c) => c.app === "nvim" && c.tools.length === 3),
  );
  const app = daemon.connectors.snapshot().find((c) => c.app === "nvim")!;
  check(
    "nvim registers as an app with show, locations, view and its skill",
    app.tools.join() === "show,locations,view" && app.skills?.length === 1,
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

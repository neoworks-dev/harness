import { afterEach, expect, test } from "bun:test";
import { mkdtempSync, readFileSync, statSync } from "node:fs";
import { connect } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { silentLogger } from "../src/log.ts";
import { isTailscaleAddress, remoteFromEnv, remoteToken, tailscaleAddress } from "../src/remote.ts";
import { startTestDaemon, type TestDaemon } from "../src/testing.ts";

const cleanups: (() => Promise<void>)[] = [];
afterEach(async () => {
  for (const cleanup of cleanups.splice(0).reverse()) await cleanup();
});

const TOKEN = "a".repeat(64);

/** A daemon whose remote listener is on loopback, so the test needs no tailnet. */
async function daemon(): Promise<TestDaemon & { remote: string }> {
  const d = await startTestDaemon({ remote: { hostname: "127.0.0.1", port: 0, token: TOKEN } });
  cleanups.push(() => d.stop());
  const remote = d.info.remote;
  if (!remote) throw new Error("no remote listener");
  return { ...d, remote };
}

const HeaderSocket = WebSocket as unknown as new (
  url: string,
  options?: { headers: Record<string, string> },
) => WebSocket;

function dial(url: string, headers?: Record<string, string>): Promise<"open" | "refused"> {
  const ws = new HeaderSocket(url, headers ? { headers } : undefined);
  return new Promise((resolve) => {
    ws.onopen = () => {
      ws.close();
      resolve("open");
    };
    ws.onerror = () => resolve("refused");
  });
}

test("Tailscale's range is 100.64.0.0/10", () => {
  expect(isTailscaleAddress("100.116.82.4")).toBe(true);
  expect(isTailscaleAddress("100.64.0.1")).toBe(true);
  expect(isTailscaleAddress("100.127.255.255")).toBe(true);
  expect(isTailscaleAddress("100.128.0.1")).toBe(false);
  expect(isTailscaleAddress("100.63.0.1")).toBe(false);
  expect(isTailscaleAddress("192.168.1.2")).toBe(false);
  expect(isTailscaleAddress("100.116.82")).toBe(false);
});

test("the Tailscale address is found among the interfaces", () => {
  const iface = (
    address: string,
    family: "IPv4" | "IPv6" = "IPv4",
  ): { address: string; family: "IPv4" | "IPv6"; internal: boolean } => ({
    address,
    family,
    internal: false,
  });
  expect(
    tailscaleAddress({
      wlan0: [iface("192.168.31.118")],
      tailscale0: [iface("fd7a::1", "IPv6"), iface("100.116.82.4")],
    }),
  ).toBe("100.116.82.4");
  expect(tailscaleAddress({ wlan0: [iface("192.168.31.118")] })).toBeUndefined();
});

test("the token is made once and kept, readable only by the user", () => {
  const path = join(mkdtempSync(join(tmpdir(), "neo-remote-")), "data", "remote.json");
  const first = remoteToken(path);
  expect(first).toHaveLength(64);
  expect(remoteToken(path)).toBe(first);
  expect(statSync(path).mode & 0o777).toBe(0o600);
  expect(JSON.parse(readFileSync(path, "utf8"))).toEqual({ token: first });
});

test("NEO_REMOTE is off by default and says why it can't listen", () => {
  const path = join(mkdtempSync(join(tmpdir(), "neo-remote-")), "remote.json");
  expect(remoteFromEnv({}, path)).toBeUndefined();
  expect(remoteFromEnv({ NEO_REMOTE: "off" }, path)).toBeUndefined();
  expect(remoteFromEnv({ NEO_REMOTE: "lan" }, path)).toHaveProperty("error");
  expect(remoteFromEnv({ NEO_REMOTE: "tailscale" }, path, () => undefined)).toHaveProperty("error");
  const on = remoteFromEnv({ NEO_REMOTE: "tailscale" }, path, () => "100.116.82.4");
  expect(on).toMatchObject({ hostname: "100.116.82.4", port: 7710 });
});

test("config.json's remote turns it on, and the environment overrides it", () => {
  const path = join(mkdtempSync(join(tmpdir(), "neo-remote-")), "remote.json");
  const tailnet = (): string => "100.116.82.4";
  expect(remoteFromEnv({}, path, tailnet, { remote: "tailscale" })).toMatchObject({ port: 7710 });
  expect(
    remoteFromEnv({}, path, tailnet, { remote: { listen: "tailscale", port: 9000 } }),
  ).toMatchObject({
    port: 9000,
  });
  expect(
    remoteFromEnv({ NEO_REMOTE: "off" }, path, tailnet, { remote: "tailscale" }),
  ).toBeUndefined();
  expect(
    remoteFromEnv({ NEO_REMOTE_PORT: "9100" }, path, tailnet, { remote: "tailscale" }),
  ).toMatchObject({
    port: 9100,
  });
  expect(remoteFromEnv({}, path, tailnet, { remote: "off" })).toBeUndefined();
  expect(remoteFromEnv({}, path, tailnet, { proxy: {} })).toBeUndefined();
});

test("the remote /bus takes the token and nothing else", async () => {
  const d = await daemon();
  expect(await dial(`${d.remote}/bus?token=${TOKEN}`)).toBe("open");
  expect(await dial(`${d.remote}/bus`, { authorization: `Bearer ${TOKEN}` })).toBe("open");
  expect(await dial(`${d.remote}/bus?token=${"b".repeat(64)}`)).toBe("refused");
  // The local listener's token is not the remote one.
  expect(await dial(`${d.remote}/bus?token=${d.info.token}`)).toBe("refused");
});

/** The Sec-WebSocket-Extensions a listener answers a handshake offering permessage-deflate with. */
async function extensions(base: string, token: string): Promise<string | null> {
  const url = new URL(`${base.replace("ws", "http")}/bus`);
  const head = await new Promise<string>((resolve, reject) => {
    const socket = connect(Number(url.port), url.hostname, () => {
      socket.write(
        `GET /bus?token=${token} HTTP/1.1\r\nHost: ${url.host}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n` +
          `Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n` +
          `Sec-WebSocket-Extensions: permessage-deflate; client_max_window_bits\r\n\r\n`,
      );
    });
    let got = "";
    socket.on("data", (chunk) => {
      got += chunk.toString("latin1");
      if (got.includes("\r\n\r\n")) {
        socket.destroy();
        resolve(got.slice(0, got.indexOf("\r\n\r\n")));
      }
    });
    socket.on("error", reject);
  });
  expect(head).toStartWith("HTTP/1.1 101");
  const line = head.split("\r\n").find((l) => l.toLowerCase().startsWith("sec-websocket-extensions:"));
  return line ? line.slice(line.indexOf(":") + 1).trim() : null;
}

test("the remote /bus compresses, the local one doesn't", async () => {
  const d = await daemon();
  expect(await extensions(d.remote, TOKEN)).toStartWith("permessage-deflate");
  expect(await extensions(d.info.url, d.info.token)).toBeNull();
});

test("the remote listener refuses browser pages, even loopback ones", async () => {
  const d = await daemon();
  expect(await dial(`${d.remote}/bus?token=${TOKEN}`, { origin: "http://127.0.0.1:3000" })).toBe(
    "refused",
  );
});

test("the remote listener serves assets to read, not to upload, and no /mcp", async () => {
  const d = await daemon();
  const http = d.remote.replace("ws", "http");
  const local = await fetch(`${d.info.url}/assets?name=a.txt&mime=text/plain`, {
    method: "POST",
    body: "hello",
    headers: { authorization: `Bearer ${d.info.token}` },
  });
  const { handle } = (await local.json()) as { handle: string };
  const id = handle.slice("asset://".length);
  const read = await fetch(`${http}/assets/${id}?token=${TOKEN}`);
  expect(read.status).toBe(200);
  expect(await read.text()).toBe("hello");
  const upload = await fetch(`${http}/assets?name=b.txt`, {
    method: "POST",
    body: "x",
    headers: { authorization: `Bearer ${TOKEN}` },
  });
  expect(upload.status).toBe(404);
  const mcp = await fetch(`${http}/mcp`, { headers: { authorization: `Bearer ${TOKEN}` } });
  expect(mcp.status).toBe(404);
});

test("a remote port already taken leaves the daemon running without the remote listener", async () => {
  const taken = Bun.serve({ hostname: "127.0.0.1", port: 0, fetch: () => new Response("busy") });
  cleanups.push(() => taken.stop(true));
  const warnings: string[] = [];
  const log = { ...silentLogger, warn: (message: string) => warnings.push(message) };
  const d = await startTestDaemon({
    log,
    remote: { hostname: "127.0.0.1", port: taken.port ?? 0, token: TOKEN },
  });
  cleanups.push(() => d.stop());
  expect(d.info.remote).toBeUndefined();
  expect(warnings.some((w) => w.startsWith("no remote listener"))).toBe(true);
  expect(await dial(`${d.info.url.replace("http", "ws")}/bus?token=${d.info.token}`)).toBe("open");
});

// Serves the hub as WebSocket at /bus on two listeners:
// - a Unix socket (mode 0600) for local native clients like the Go CLI;
// - 127.0.0.1 TCP with a per-start bearer token, for runtimes without Unix-socket WebSockets
//   (Bun, browsers) and for MCP clients (/mcp, the gateway). Clients find the URL and token in
//   daemon.json next to the socket (mode 0600). A request from a browser page must come from a
//   page on this machine (its Origin is a loopback address): see isLoopbackOrigin.
import { timingSafeEqual } from "node:crypto";
import { chmodSync, existsSync, mkdirSync, unlinkSync, writeFileSync } from "node:fs";
import { dirname } from "node:path";
import type { Server, ServerWebSocket, WebSocketHandler } from "bun";
import type { AssetStore } from "./assets.ts";
import type { ClientHandle, Hub } from "./hub.ts";
import type { Logger } from "./log.ts";
import type { DaemonPaths } from "./paths.ts";
import type { RemoteListen } from "./remote.ts";

interface SocketData {
  handle?: ClientHandle;
  /** The remote client's address, for the log. */
  peer?: string;
  /** A frame was dropped: the socket is closing so the client starts over. */
  dropped?: boolean;
}

export interface DaemonInfoFile {
  pid: number;
  protocol: number;
  socket: string;
  /** Base URL of the TCP listener: `${url}/bus?token=…` (WebSocket) and `${url}/mcp`. */
  url: string;
  token: string;
  /** The remote listener's base URL (ws://…), when there is one; its token is in remote.json. */
  remote?: string;
}

export interface ServerOptions {
  paths: Pick<DaemonPaths, "socket" | "info">;
  /** TCP port on 127.0.0.1; 0 picks a free one. */
  port: number;
  protocol: number;
  /** Handles /mcp on the TCP listener (already authenticated). */
  mcp?: (req: Request) => Promise<Response>;
  /** Serves /assets on the TCP listener: GET /assets/<id>, POST /assets (raw bytes). */
  assets?: AssetStore;
  /** A third listener for other devices (remote.ts): /bus and GET /assets, its own token. */
  remote?: RemoteListen;
  /**
   * The remote listener couldn't start (its port is taken: another daemon, a test's beside the
   * user's). The daemon runs without it, as when Tailscale isn't up; this says why.
   */
  onRemoteError?: (message: string) => void;
  /** Says when another device connects and why it left. */
  log?: Logger;
}

export interface BusServer {
  info: DaemonInfoFile;
  stop(): Promise<void>;
}

/** True if something answers on the socket (another daemon is running). */
async function isLive(socket: string): Promise<boolean> {
  try {
    await fetch("http://localhost/", { unix: socket, signal: AbortSignal.timeout(1000) });
    return true;
  } catch {
    return false;
  }
}

function sameToken(given: string | null, token: string): boolean {
  if (given === null || given.length !== token.length) return false;
  return timingSafeEqual(Buffer.from(given), Buffer.from(token));
}

function bearer(req: Request): string | null {
  const header = req.headers.get("authorization");
  if (header?.startsWith("Bearer ")) return header.slice("Bearer ".length);
  return null;
}

/**
 * Whether a browser page at `origin` is on this machine: http on 127.0.0.1 or localhost, any port
 * (the GUI's web build is served by its own host on another port). Anything else, and the opaque
 * origin `null` of a sandboxed frame or a file, is a page that must not reach the daemon.
 */
export function isLoopbackOrigin(origin: string): boolean {
  let url: URL;
  try {
    url = new URL(origin);
  } catch {
    return false;
  }
  return url.protocol === "http:" && (url.hostname === "127.0.0.1" || url.hostname === "localhost");
}

/**
 * A browser page sends `Origin` on a WebSocket and on cross-origin requests; the token alone
 * would let any page that learned it in. Clients that are not browsers send none and pass.
 */
function allowedOrigin(req: Request): string | null | false {
  const origin = req.headers.get("origin");
  if (origin === null) return null;
  return isLoopbackOrigin(origin) ? origin : false;
}

/** Lets a loopback page read the answer (and send its Authorization header) across ports. */
function cors(res: Response, origin: string | null): Response {
  if (origin === null) return res;
  res.headers.set("access-control-allow-origin", origin);
  res.headers.append("vary", "origin");
  return res;
}

function preflight(origin: string | null): Response {
  return cors(
    new Response(null, {
      status: 204,
      headers: {
        "access-control-allow-methods": "GET, POST",
        "access-control-allow-headers": "authorization, content-type",
        "access-control-max-age": "600",
      },
    }),
    origin,
  );
}

/** Frames from this size on go compressed to a remote client; smaller ones aren't worth it. */
const COMPRESS_FROM = 1024;

/**
 * How much a remote client may fall behind before its socket is closed. Past it Bun drops frames,
 * and a client missing a view patch shows a wrong chat until it resubscribes; closed, it
 * reconnects and gets fresh snapshots.
 */
const REMOTE_BACKLOG = 4 * 1024 * 1024;

function websocketHandler(hub: Hub, remote = false, log?: Logger): WebSocketHandler<SocketData> {
  return {
    data: {} as SocketData,
    maxPayloadLength: 16 * 1024 * 1024,
    // Another device (the phone, often on mobile data) gets views about a quarter of their size.
    // Local clients don't: on one machine bytes cost less than the CPU to squeeze them.
    perMessageDeflate: remote,
    ...(remote ? { backpressureLimit: REMOTE_BACKLOG } : {}),
    open(ws: ServerWebSocket<SocketData>) {
      if (remote) {
        ws.data.peer = ws.remoteAddress;
        log?.info(`remote client connected from ${ws.data.peer}`);
      }
      ws.data.handle = hub.connect(
        {
          send: (frame) => {
            if (ws.data.dropped) return;
            // 0: dropped, the client's backlog is full. Every later frame would land on a view
            // that is already wrong, so end the connection instead.
            if (ws.send(frame, remote && frame.length >= COMPRESS_FROM) === 0) {
              ws.data.dropped = true;
              log?.warn(`client ${ws.data.peer ?? "local"} fell behind; closing its connection`);
              ws.close(1013, "fell behind");
            }
          },
        },
        { remote },
      );
    },
    message(ws, message) {
      ws.data.handle?.receive(typeof message === "string" ? message : message.toString());
    },
    close(ws, code, reason) {
      if (remote) log?.info(`remote client ${ws.data.peer} left (${code}${reason ? ` ${reason}` : ""})`);
      ws.data.handle?.closed();
    },
  };
}

function upgrade(req: Request, srv: Server<SocketData>): Response | undefined {
  if (srv.upgrade(req, { data: {} })) return undefined;
  return new Response("expected a WebSocket upgrade", { status: 426 });
}

async function serveAssets(req: Request, url: URL, assets: AssetStore): Promise<Response> {
  if (req.method === "POST" && url.pathname === "/assets") {
    const bytes = new Uint8Array(await req.arrayBuffer());
    const params: Parameters<AssetStore["put"]>[0] = { bytes };
    for (const key of ["name", "mime", "app"] as const) {
      const value = url.searchParams.get(key);
      if (value !== null) params[key] = value;
    }
    try {
      return Response.json(assets.put(params));
    } catch (err) {
      return new Response(String(err), { status: 400 });
    }
  }
  const id = url.pathname.slice("/assets/".length);
  const asset = req.method === "GET" ? assets.get(id) : undefined;
  if (!asset) return new Response("not found", { status: 404 });
  return new Response(Bun.file(asset.path), {
    headers: {
      "content-type": asset.mime,
      "cache-control": "private, max-age=31536000, immutable",
      "x-content-type-options": "nosniff",
      // An SVG or HTML asset must not run script on the daemon's origin.
      "content-security-policy": "sandbox; default-src 'none'; style-src 'unsafe-inline'",
    },
  });
}

/**
 * The listener other devices reach (remote.ts): the bus and reading assets, nothing else. No
 * browser page may use it (any Origin is refused): only native clients like the phone app.
 */
function startRemote(
  hub: Hub,
  remote: RemoteListen,
  assets: AssetStore | undefined,
  log: Logger | undefined,
): Server<SocketData> {
  return Bun.serve<SocketData>({
    hostname: remote.hostname,
    port: remote.port,
    idleTimeout: 0,
    async fetch(req, srv) {
      if (req.headers.get("origin") !== null) {
        return new Response("origin not allowed", { status: 403 });
      }
      const url = new URL(req.url);
      const given = bearer(req) ?? url.searchParams.get("token");
      if (!sameToken(given, remote.token)) return new Response("unauthorized", { status: 401 });
      if (url.pathname === "/bus") return upgrade(req, srv);
      if (url.pathname.startsWith("/assets/") && assets && req.method === "GET") {
        return serveAssets(req, url, assets);
      }
      return new Response("not found", { status: 404 });
    },
    websocket: websocketHandler(hub, true, log),
  });
}

export async function startServer(hub: Hub, options: ServerOptions): Promise<BusServer> {
  const { socket, info: infoPath } = options.paths;
  mkdirSync(dirname(socket), { recursive: true, mode: 0o700 });
  if (existsSync(socket)) {
    if (await isLive(socket)) throw new Error(`another daemon is already listening on ${socket}`);
    unlinkSync(socket); // stale, left by a crash
  }

  const unix = Bun.serve<SocketData>({
    unix: socket,
    fetch(req, srv) {
      if (new URL(req.url).pathname === "/bus") return upgrade(req, srv);
      return new Response("neo daemon\n");
    },
    websocket: websocketHandler(hub),
  });
  chmodSync(socket, 0o600);

  const token = Buffer.from(crypto.getRandomValues(new Uint8Array(32))).toString("hex");
  const tcp = Bun.serve<SocketData>({
    hostname: "127.0.0.1",
    port: options.port,
    idleTimeout: 0, // MCP streams and WebSockets stay open
    async fetch(req, srv) {
      const url = new URL(req.url);
      const origin = allowedOrigin(req);
      if (origin === false) return new Response("origin not allowed", { status: 403 });
      if (url.pathname === "/bus") {
        // Browsers can't set headers on WebSockets, so the token may come as a query parameter.
        if (!sameToken(bearer(req) ?? url.searchParams.get("token"), token)) {
          return new Response("unauthorized", { status: 401 });
        }
        return upgrade(req, srv);
      }
      if (url.pathname.startsWith("/assets") && options.assets) {
        if (req.method === "OPTIONS") return preflight(origin);
        // GET may carry the token as a query parameter so <img src> works in browsers.
        const given = bearer(req) ?? (req.method === "GET" ? url.searchParams.get("token") : null);
        if (!sameToken(given, token))
          return cors(new Response("unauthorized", { status: 401 }), origin);
        return cors(await serveAssets(req, url, options.assets), origin);
      }
      if (url.pathname === "/mcp" && options.mcp) {
        if (!sameToken(bearer(req), token)) return new Response("unauthorized", { status: 401 });
        return options.mcp(req);
      }
      return new Response("not found", { status: 404 });
    },
    websocket: websocketHandler(hub),
  });

  let remote: Server<SocketData> | undefined;
  if (options.remote) {
    try {
      remote = startRemote(hub, options.remote, options.assets, options.log);
    } catch (err) {
      const where = `${options.remote.hostname}:${options.remote.port}`;
      options.onRemoteError?.(`can't listen on ${where}: ${String(err)}`);
    }
  }

  const info: DaemonInfoFile = {
    pid: process.pid,
    protocol: options.protocol,
    socket,
    url: `http://127.0.0.1:${tcp.port}`,
    token,
  };
  if (remote) info.remote = `ws://${options.remote?.hostname}:${remote.port}`;
  writeFileSync(infoPath, `${JSON.stringify(info, null, 2)}\n`, { mode: 0o600 });

  return {
    info,
    async stop() {
      await Promise.all([unix.stop(true), tcp.stop(true), remote?.stop(true)]);
      for (const path of [socket, infoPath]) if (existsSync(path)) unlinkSync(path);
    },
  };
}

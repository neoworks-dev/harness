// Shells on this machine in pseudo-terminals, for clients that drive them over the bus (the phone's
// terminal screen). A terminal belongs to nobody: it outlives the connection that opened it, like
// a tmux window, and ends when closed or when its shell exits. What it printed last is kept (a
// bounded tail) so a client that attaches later gets its screen back.
import { randomBytes } from "node:crypto";
import { statSync } from "node:fs";
import { homedir } from "node:os";
import { isAbsolute } from "node:path";
import type { Terminal } from "@neoworks-dev/neo-protocol/types";
import { BadRequestError } from "./focus.ts";
import { NotFoundError } from "./sessions.ts";

/** How much of a terminal's output is kept for clients that attach later. */
export const SCROLLBACK_BYTES = 256 * 1024;

/** The few calls made on a running shell; Bun's spawn with a terminal gives them. */
export interface Pty {
  write(data: string): void;
  resize(cols: number, rows: number): void;
  /** Hangs up on the shell. */
  kill(): void;
  /** Its exit code; null when a signal ended it. */
  exited: Promise<number | null>;
}

export type SpawnPty = (options: {
  shell: string;
  cwd: string;
  cols: number;
  rows: number;
  output: (bytes: Uint8Array) => void;
}) => Pty;

/** A login shell in a real pseudo-terminal, from Bun itself. */
export const spawnPty: SpawnPty = ({ shell, cwd, cols, rows, output }) => {
  const env: Record<string, string | undefined> = { ...process.env, TERM: "xterm-256color" };
  env.COLORTERM = "truecolor";
  const proc = Bun.spawn([shell, "-l"], {
    cwd,
    env,
    terminal: { cols, rows, data: (_terminal, bytes) => output(bytes) },
  });
  const terminal = proc.terminal;
  if (!terminal) throw new Error("this Bun can't open a pseudo-terminal");
  return {
    write: (data) => terminal.write(data),
    resize: (c, r) => terminal.resize(c, r),
    kill: () => {
      proc.kill("SIGHUP");
      terminal.close();
    },
    exited: proc.exited.then(() => proc.exitCode),
  };
};

/** The last `limit` bytes of what was written, in chunks as they came. */
export class Scrollback {
  private chunks: Uint8Array[] = [];
  private size = 0;

  constructor(private readonly limit = SCROLLBACK_BYTES) {}

  push(bytes: Uint8Array): void {
    this.chunks.push(bytes);
    this.size += bytes.length;
    while (this.size > this.limit && this.chunks.length > 0) {
      const first = this.chunks[0] as Uint8Array;
      const over = this.size - this.limit;
      if (first.length <= over) {
        this.chunks.shift();
        this.size -= first.length;
      } else {
        this.chunks[0] = first.subarray(over);
        this.size -= over;
      }
    }
  }

  bytes(): Uint8Array {
    return Buffer.concat(this.chunks);
  }
}

interface Running {
  info: Terminal;
  pty: Pty;
  scrollback: Scrollback;
}

type OutputListener = (terminal: string, bytes: Uint8Array) => void;
type ExitListener = (terminal: string, code: number | undefined) => void;

export class Terminals {
  private readonly running = new Map<string, Running>();
  private readonly outputListeners: OutputListener[] = [];
  private readonly exitListeners: ExitListener[] = [];

  constructor(
    private readonly options: {
      spawn?: SpawnPty;
      shell?: string;
      home?: string;
      scrollbackBytes?: number;
    } = {},
  ) {}

  onOutput(listener: OutputListener): void {
    this.outputListeners.push(listener);
  }

  onExit(listener: ExitListener): void {
    this.exitListeners.push(listener);
  }

  open(request: { cwd?: string; cols: number; rows: number }): Terminal {
    const cwd = request.cwd ?? this.home();
    if (!isAbsolute(cwd)) throw new BadRequestError(`cwd must be absolute: ${cwd}`);
    if (!statSync(cwd, { throwIfNoEntry: false })?.isDirectory()) {
      throw new BadRequestError(`no directory ${cwd}`);
    }
    const shell = this.shell();
    const id = `t_${randomBytes(3).toString("hex")}`;
    const scrollback = new Scrollback(this.options.scrollbackBytes);
    const info: Terminal = {
      terminal: id,
      cwd,
      shell,
      cols: request.cols,
      rows: request.rows,
      createdAt: Date.now(),
    };
    const pty = (this.options.spawn ?? spawnPty)({
      shell,
      cwd,
      cols: request.cols,
      rows: request.rows,
      output: (bytes) => {
        // A copy: the PTY may reuse its buffer for the next read.
        const own = new Uint8Array(bytes);
        scrollback.push(own);
        for (const listener of this.outputListeners) listener(id, own);
      },
    });
    this.running.set(id, { info, pty, scrollback });
    void pty.exited.then((code) => this.ended(id, code ?? undefined));
    return { ...info };
  }

  list(): Terminal[] {
    return [...this.running.values()].map(({ info }) => ({ ...info }));
  }

  /** The terminal and what it printed lately. */
  attach(id: string): { terminal: Terminal; scrollback: Uint8Array } {
    const running = this.require(id);
    return { terminal: { ...running.info }, scrollback: running.scrollback.bytes() };
  }

  has(id: string): boolean {
    return this.running.has(id);
  }

  write(id: string, data: string): void {
    this.require(id).pty.write(data);
  }

  resize(id: string, cols: number, rows: number): void {
    const running = this.require(id);
    if (running.info.cols === cols && running.info.rows === rows) return;
    running.info.cols = cols;
    running.info.rows = rows;
    running.pty.resize(cols, rows);
  }

  /** Hangs up on the shell; the exit listeners hear of it once it is gone. */
  close(id: string): void {
    this.require(id).pty.kill();
  }

  /** Ends them all (the daemon is stopping). */
  closeAll(): void {
    for (const { pty } of this.running.values()) pty.kill();
  }

  /** Where a terminal opened without a cwd starts. */
  private home(): string {
    if (this.options.home !== undefined) return this.options.home;
    return homedir();
  }

  /** The shell terminals run: the configured one, else the user's, else sh. */
  private shell(): string {
    if (this.options.shell !== undefined) return this.options.shell;
    if (process.env.SHELL !== undefined && process.env.SHELL !== "") return process.env.SHELL;
    return "/bin/sh";
  }

  private ended(id: string, code: number | undefined): void {
    if (!this.running.delete(id)) return;
    for (const listener of this.exitListeners) listener(id, code);
  }

  private require(id: string): Running {
    const running = this.running.get(id);
    if (!running) throw new NotFoundError(`no terminal ${id}`);
    return running;
  }
}

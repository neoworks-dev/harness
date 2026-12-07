// An app asking the user a question (app.ask on the bus): Kit before it acts in a page, say. The
// daemon asks it the way it asks its own questions (Asker): a permission_request in the session,
// which the session's `asking` counts, every client draws and the phone notifies about, and which
// any client answers (neo.permit). Nothing here keeps a second list of questions: this only ties
// each one to the connection that asked it, so it is withdrawn when the app goes away or says so,
// and declined when the session's turn is cancelled.
import type { AppAskParams, PermissionRequest } from "@neoworks-dev/neo-protocol/types";
import type { Asker } from "./asker.ts";
import { BadRequestError, NotFoundError } from "./sessions.ts";

export interface AppAsksOptions {
  asker: Asker;
  /** The agent's current session: where a question without a session goes. */
  current: () => string | undefined;
  exists: (session: string) => boolean;
  /** What to call the app on a card; undefined: its name. */
  title: (app: string) => string | undefined;
}

interface Open {
  session: string;
  abort: AbortController;
}

/** `Owner` is whatever stands for the connection (the hub's client): only compared. */
export class AppAsks<Owner extends object> {
  /** Each owner's open questions by the id it asked them with (the app.ask envelope's id). */
  private readonly open = new Map<Owner, Map<string, Open>>();

  constructor(private readonly options: AppAsksOptions) {}

  /**
   * Asks for `app` and waits for the user: resolves with the option picked, or undefined when
   * nobody picked one (withdrawn, the turn cancelled, the session removed).
   */
  async ask(
    owner: Owner,
    id: string,
    app: string,
    params: AppAskParams,
  ): Promise<string | undefined> {
    const session = params.session ?? this.options.current();
    if (session === undefined) throw new BadRequestError("the agent has no session to ask in");
    if (!this.options.exists(session)) throw new NotFoundError(`no session ${session}`);
    const ids = params.options.map((option) => option.id);
    if (new Set(ids).size !== ids.length) throw new BadRequestError("options need distinct ids");
    const asks = this.open.get(owner) ?? new Map<string, Open>();
    if (asks.has(id)) throw new BadRequestError(`${id} is already asking`);
    const entry: Open = { session, abort: new AbortController() };
    asks.set(id, entry);
    this.open.set(owner, asks);
    const question: Omit<PermissionRequest, "id"> = {
      type: "permission_request",
      agent: app,
      title: params.title,
      kind: "other",
      details: [{ key: "App", value: this.options.title(app) ?? app }],
      options: params.options,
    };
    if (params.detail !== undefined && params.detail !== "") {
      question.content = [{ type: "text", text: params.detail }];
    }
    try {
      return await this.options.asker.ask(session, question, entry.abort.signal);
    } finally {
      asks.delete(id);
      if (asks.size === 0 && this.open.get(owner) === asks) this.open.delete(owner);
    }
  }

  /** The app took its question back. One that was answered meanwhile is nothing to take back. */
  withdraw(owner: Owner, id: string): void {
    this.open.get(owner)?.get(id)?.abort.abort();
  }

  /** The connection is gone: so are its questions. */
  disconnect(owner: Owner): void {
    for (const entry of this.open.get(owner)?.values() ?? []) entry.abort.abort();
  }

  /** The session's turn was cancelled: what apps asked in it is declined. */
  cancel(session: string): void {
    for (const asks of this.open.values()) {
      for (const entry of asks.values()) if (entry.session === session) entry.abort.abort();
    }
  }
}

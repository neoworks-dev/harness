// An app telling the session's agent something (app.message on the bus): Kit, when a support chat
// a bot watches gets a reply. The Messenger delivers it like any message to `main`: logged as an
// agent_message from the app's name, read at the agent's next tool call while it works, a turn of
// its own when it is idle. This only resolves where it goes; the rate and the folding of what
// piles up are the Messenger's (Messenger.fromApp).
import type { AppMessageParams } from "@neoworks-dev/neo-protocol/types";
import { BadRequestError, NotFoundError } from "./sessions.ts";

export interface AppMessagesOptions {
  /** Queues the message for the session's agent: why not, when it can't be. */
  deliver: (session: string, app: string, text: string) => string | undefined;
  /** The agent's current session: where a message without a session goes. */
  current: () => string | undefined;
  exists: (session: string) => boolean;
}

export class AppMessages {
  constructor(private readonly options: AppMessagesOptions) {}

  /** Throws BadRequestError / NotFoundError for a message that can't be delivered. */
  send(app: string, params: AppMessageParams): void {
    const session = params.session ?? this.options.current();
    if (session === undefined) throw new BadRequestError("the agent has no session to message");
    if (!this.options.exists(session)) throw new NotFoundError(`no session ${session}`);
    const refused = this.options.deliver(session, app, params.text);
    if (refused !== undefined) throw new BadRequestError(refused);
  }
}

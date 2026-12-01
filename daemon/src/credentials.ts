// Which key a request to a provider goes with: the provider's env var (pi-ai's) -> NEO_API_KEY ->
// neo's accounts file -> pi's. In the files an API key counts as it is and an OAuth login as its
// access token, refreshed first (and written back to the file it came from) when expired. Asked
// per request, so a login added while the daemon runs is picked up.
import { getEnvApiKey, getProviders } from "@earendil-works/pi-ai/compat";
import {
  accountProviders,
  type AuthDeps,
  resolveAccount,
  type ResolvedAccount,
} from "./accounts.ts";
import type { AuthPaths } from "./paths.ts";

/** Where a provider's credential comes from; the first that has one, in `resolve`'s order. */
export type CredentialSource = "env" | "config" | "neo" | "pi";

export interface ProviderCredential {
  provider: string;
  source: CredentialSource;
}

export interface CredentialOptions extends AuthPaths {
  /** NEO_API_KEY: for any provider whose own env var is not set. */
  apiKey?: string;
  /** The configured provider: the one NEO_API_KEY is listed for. */
  provider?: string;
  /** Replaces pi-ai's OAuth refresh and the clock; for tests. */
  deps?: AuthDeps;
}

export interface Credentials {
  /** The key for a provider; undefined when there is none. Throws when a refresh fails. */
  resolve(provider: string): Promise<ResolvedAccount | undefined>;
  /** Every provider with a credential, in pi-ai's order. Reads, never refreshes or writes. */
  list(): ProviderCredential[];
  /** The providers of `list`. */
  providers(): string[];
  /** What to tell the user when a provider has none. */
  missing(provider: string): string;
}

export function createCredentials(options: CredentialOptions): Credentials {
  const { authPath, piAuthPath, apiKey, provider: configured, deps } = options;
  const list = (): ProviderCredential[] => {
    const ours = new Set(accountProviders(authPath, deps?.oauthProvider));
    const pis = new Set(accountProviders(piAuthPath, deps?.oauthProvider));
    const found: ProviderCredential[] = [];
    for (const provider of getProviders()) {
      let source: CredentialSource | undefined;
      if (getEnvApiKey(provider)) source = "env";
      else if (apiKey && provider === configured) source = "config";
      else if (ours.has(provider)) source = "neo";
      else if (pis.has(provider)) source = "pi";
      if (source) found.push({ provider, source });
    }
    return found;
  };
  return {
    async resolve(provider) {
      const fromEnv = getEnvApiKey(provider);
      if (fromEnv) return { apiKey: fromEnv };
      if (apiKey) return { apiKey };
      return (
        (await resolveAccount(authPath, provider, deps)) ??
        (await resolveAccount(piAuthPath, provider, deps))
      );
    },
    list,
    providers: () => list().map((credential) => credential.provider),
    missing(provider) {
      const providerVar = `${provider.toUpperCase().replaceAll("-", "_")}_API_KEY`;
      return (
        `No API key or login for provider "${provider}". Set ${providerVar} or NEO_API_KEY ` +
        `in the daemon's environment, or add it to ${authPath} (pi's ${piAuthPath} works too).`
      );
    },
  };
}

/**
 * The real client address of a browser, passed on to the API (U-40).
 *
 * Every request of the web app reaches the API from the web server, so by connection address all web users look like one client and
 * would share one rate-limit bucket (20 failed class-code tries per 15 minutes would lock a whole school out). The web server
 * therefore tells the API who the browser really is, in two headers the API trusts only together:
 *
 * - `X-School-Web-Secret`: the secret both services share (`SCHOOL_WEB_FORWARDED_IP_SECRET`);
 * - `X-School-Client-Ip`: ONE IPv4 or IPv6 literal.
 *
 * Trust model (do not weaken):
 * - Nothing is sent unless the secret is configured (at least 32 characters). The secret goes only to the API, server to server,
 *   and never reaches the browser.
 * - The client address is read ONLY from the header the deployment's reverse proxy sets (`SCHOOL_WEB_CLIENT_IP_HEADER`, default
 *   `x-forwarded-for`; Cloudflare's `cf-connecting-ip` is the alternative) and ONLY when `SCHOOL_WEB_TRUST_PROXY=true`. With trust
 *   off, no header is read at all. The proxy must OVERWRITE that header (never append to what the client sent), and the web
 *   container must not be reachable except through the proxy, or a client could name any address (and so pick its own bucket).
 * - The first hop only (the proxy's own record of the client), never a later one; a value that is not a single valid IP literal is
 *   dropped (the API then counts the web server's own address).
 * - Whatever X-School-* headers a browser sends are discarded (`buildUpstreamHeaders`): they can only come from this module.
 */

export const SECRET_HEADER = "X-School-Web-Secret";
export const IP_HEADER = "X-School-Client-Ip";

export const MIN_SECRET_LENGTH = 32;

const DEFAULT_CLIENT_IP_HEADER = "x-forwarded-for";

export interface ForwardingConfig {
  secret: string;
  /** Read the client address from `header` (the reverse proxy is trusted to set it). */
  trustProxy: boolean;
  /** Lower-case name of the header the reverse proxy sets. */
  header: string;
}

type Env = Record<string, string | undefined>;

/** The scheme's configuration, or null when it is off (no secret, or one that is too short to be a secret). */
export function forwardingConfig(env: Env = process.env): ForwardingConfig | null {
  const secret = env.SCHOOL_WEB_FORWARDED_IP_SECRET?.trim();
  if (!secret || secret.length < MIN_SECRET_LENGTH) return null;
  const configured = env.SCHOOL_WEB_CLIENT_IP_HEADER?.trim().toLowerCase();
  return {
    secret,
    trustProxy: env.SCHOOL_WEB_TRUST_PROXY?.trim().toLowerCase() === "true",
    header: configured && /^[a-z0-9-]{1,64}$/.test(configured) ? configured : DEFAULT_CLIENT_IP_HEADER,
  };
}

const IPV4 = /^(?:(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)$/;

/** True for one IPv4 or IPv6 literal (no port, brackets, zone or mask). Parsed locally: nothing is ever resolved. */
export function isIpLiteral(value: string): boolean {
  if (value.length === 0 || value.length > 45) return false;
  if (IPV4.test(value)) return true;
  if (!value.includes(":") || !/^[0-9a-fA-F:.]+$/.test(value)) return false;
  try {
    return new URL(`http://[${value}]/`).hostname.length > 2;
  } catch {
    return false;
  }
}

/** The client address the reverse proxy recorded in the configured header (first hop), or null. */
export function clientIpFrom(headers: Headers, config: ForwardingConfig): string | null {
  if (!config.trustProxy) return null;
  const raw = headers.get(config.header);
  if (!raw) return null;
  const first = raw.split(",")[0]?.trim() ?? "";
  return isIpLiteral(first) ? first : null;
}

/**
 * The headers to add to a call to the API made on behalf of the request with `incoming` headers: both of them, or none (scheme off,
 * proxy not trusted, no or invalid address). `config` defaults to the environment's.
 */
export function forwardedIdentityHeaders(
  incoming: Headers,
  config: ForwardingConfig | null = forwardingConfig(),
): Record<string, string> {
  if (!config) return {};
  const ip = clientIpFrom(incoming, config);
  return ip ? { [SECRET_HEADER]: config.secret, [IP_HEADER]: ip } : {};
}

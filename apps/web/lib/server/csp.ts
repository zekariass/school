/**
 * The Content-Security-Policy of every page, built per request by `proxy.ts` (pure: no `server-only`, no
 * `next/headers`, so the proxy bundle and unit tests can import it).
 *
 * Scripts: `'self'` (Next.js's own `/_next/static` chunks; this origin serves no user content, and JSON answers carry
 * `nosniff`), a fresh `'nonce-…'` per request (Next.js reads it from the request's CSP header and puts it on every inline
 * script it writes while answering) and the hashes of the few fixed inline scripts in the prerendered shell. No
 * `'unsafe-inline'`, so an injected `<script>` or `on*=` attribute never runs. `'strict-dynamic'` is deliberately absent:
 * it would switch `'self'` off, and the `<script src>` tags of the shells that Cache Components prerender at build time
 * cannot carry a per-request nonce. `'unsafe-eval'` exists only in development (React rebuilds server stacks with `eval`).
 *
 * Network destinations are exactly: this origin (pages, the BFF, Route Handlers), the object store's public origin(s) that
 * signed media links and direct uploads point at (`MEDIA_ORIGINS`), and the API's WebSocket gateway
 * (`NEXT_PUBLIC_REALTIME_URL`). Nothing is a wildcard, except the one subdomain pattern of the online classroom's provider, which
 * is added to the classroom page's policy only (`CLASSROOM_SOCKET_ORIGINS`). To allow another origin, add it here with a test
 * (docs/ops/Runbook.md, "Content-Security-Policy").
 */
import { createHash } from "node:crypto";
import { REACT_SHELL_TIMING_SCRIPT } from "@/lib/shell-scripts";
import { THEME_INIT_SCRIPT } from "@/lib/theme";

export const CSP_HEADER = "content-security-policy";

export interface CspConfig {
  /** Base64 nonce of this request (`createNonce()`). */
  nonce: string;
  /** `next dev`: allows `eval` and the dev server's hot-reload socket. */
  development: boolean;
  /** Origins of the object store (signed image links, direct uploads). */
  mediaOrigins: readonly string[];
  /** The realtime gateway's URL (ws:// or wss://), or null when there is none. */
  realtimeUrl: string | null;
  /** This site's own origin as the browser sees it: only used in development, for the hot-reload socket. */
  selfOrigin?: string | null;
  /** Adds `upgrade-insecure-requests` (production over https). */
  upgradeInsecureRequests: boolean;
  /** The online classroom page (`isClassroomPath`): adds the classroom provider's origins, on that page only. */
  classroom?: boolean;
}

/**
 * The online classroom's provider (Cloudflare RealtimeKit, M46; docs/ops/Runbook.md 9.1 and 19). Its UI kit and SDK, which run
 * on the classroom page only, call the provider's API and log endpoint, load the kit's own pictures and sounds from its asset
 * host and keep a WebSocket to the provider's signalling hosts, which are subdomains of `realtime.cloudflare.com` (the one
 * wildcard of this policy: a subdomain of that one name, on that one page, and only for `connect-src`; check it against the
 * browser console in staging, Runbook 19.4). The SDK's timers run in a worker made from a blob (`worker-src blob:`).
 * WebRTC media and TURN are not governed by CSP. No script origin is added: the kit is part of our own bundle. No Google font
 * is requested (the page never passes `googleFont`).
 */
export const CLASSROOM_API_ORIGINS: readonly string[] = ["https://api.realtime.cloudflare.com"];
export const CLASSROOM_ASSET_ORIGINS: readonly string[] = ["https://rtk-assets.realtime.cloudflare.com"];
export const CLASSROOM_SOCKET_ORIGINS: readonly string[] = ["wss://realtime.cloudflare.com", "wss://*.realtime.cloudflare.com"];

/** The classroom page of a lesson, with or without a language prefix: `/{locale}/tutoring/classroom/{bookingId}`. */
export function isClassroomPath(pathname: string): boolean {
  return /^(\/[a-z]{2,3}(-[A-Za-z]{2,4})?)?\/tutoring\/classroom\/[0-9a-fA-F-]{36}\/?$/.test(pathname);
}

/** 128 random bits, base64: unguessable and new for every request. */
export function createNonce(): string {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return btoa(String.fromCharCode(...bytes));
}

/** `'sha256-…'` of an inline script's exact text. */
export function scriptHash(source: string): string {
  return `'sha256-${createHash("sha256").update(source, "utf8").digest("base64")}'`;
}

/**
 * The fixed inline scripts of the prerendered shells (the theme bootstrap of the root layout, React's timing marker); each
 * one is allowed by its hash, never by `'unsafe-inline'`.
 */
export const INLINE_SCRIPT_HASHES: readonly string[] = [scriptHash(THEME_INIT_SCRIPT), scriptHash(REACT_SHELL_TIMING_SCRIPT)];

/**
 * http(s) origins from a comma-separated list: each entry reduced to its origin (scheme, host, port), anything else
 * (another scheme, credentials, wildcards, garbage) dropped.
 */
export function parseOrigins(value: string | null | undefined, schemes: readonly string[] = ["http:", "https:"]): string[] {
  if (!value) return [];
  const origins = new Set<string>();
  for (const raw of value.split(",")) {
    const entry = raw.trim();
    if (!entry || entry.includes("*")) continue;
    try {
      const url = new URL(entry);
      if (!schemes.includes(url.protocol) || url.username || url.password) continue;
      origins.add(`${url.protocol}//${url.host}`);
    } catch {
      // not a URL: ignored
    }
  }
  return [...origins];
}

/** The ws:// or wss:// origin of the realtime gateway's URL, else null. */
export function websocketOrigin(url: string | null | undefined): string | null {
  return parseOrigins(url, ["ws:", "wss:"])[0] ?? null;
}

function devSocketOrigin(selfOrigin: string | null | undefined): string | null {
  const origin = parseOrigins(selfOrigin)[0];
  return origin ? origin.replace(/^http/, "ws") : null;
}

export function buildContentSecurityPolicy(config: CspConfig): string {
  const media = [...config.mediaOrigins];
  const realtime = websocketOrigin(config.realtimeUrl);
  const devSocket = config.development ? devSocketOrigin(config.selfOrigin) : null;
  const classroom = config.classroom === true;

  const directives: [string, ...string[]][] = [
    ["default-src", "'self'"],
    [
      "script-src",
      "'self'",
      `'nonce-${config.nonce}'`,
      ...INLINE_SCRIPT_HASHES,
      ...(config.development ? ["'unsafe-eval'"] : []),
    ],
    // Styles allow inline: React renders `style` attributes into the HTML (Radix/shadcn positioning, progress bars, the
    // CSS variables next/font sets), and the shells that Cache Components prerender at build time cannot carry a
    // per-request nonce; a nonce would also switch `'unsafe-inline'` off for those attributes. Scripts never get this.
    ["style-src", "'self'", "'unsafe-inline'"],
    ["img-src", "'self'", "data:", "blob:", ...media, ...(classroom ? CLASSROOM_ASSET_ORIGINS : [])],
    ["font-src", "'self'"],
    [
      "connect-src",
      "'self'",
      ...media,
      ...(realtime ? [realtime] : []),
      ...(devSocket ? [devSocket] : []),
      ...(classroom ? [...CLASSROOM_API_ORIGINS, ...CLASSROOM_ASSET_ORIGINS, ...CLASSROOM_SOCKET_ORIGINS] : []),
    ],
    // The QR scanner's <video> shows a camera stream (srcObject, which no fetch directive governs) and decodes on the main
    // thread (jsQR, a same-origin chunk). The library's audio player (M19) plays a recording from the object store's signed
    // link, so `media-src` names the same `MEDIA_ORIGINS` as `img-src` and nothing else; workers come from nowhere else.
    ["media-src", "'self'", ...media, ...(classroom ? CLASSROOM_ASSET_ORIGINS : [])],
    ["worker-src", "'self'", ...(classroom ? ["blob:"] : [])],
    ["manifest-src", "'self'"],
    ["frame-src", "'none'"],
    ["object-src", "'none'"],
    ["base-uri", "'none'"],
    ["form-action", "'self'"],
    ["frame-ancestors", "'none'"],
  ];
  if (config.upgradeInsecureRequests) directives.push(["upgrade-insecure-requests"]);
  return directives.map((d) => d.join(" ")).join("; ");
}

/** What `proxy.ts` knows about the deployment, read from the environment. */
export interface CspEnvironment {
  nodeEnv: string | undefined;
  /** `MEDIA_ORIGINS`: comma-separated object-store origins (the API's `SCHOOL_STORAGE_PUBLIC_ENDPOINT`). */
  mediaOrigins: string | undefined;
  /** `NEXT_PUBLIC_REALTIME_URL`. */
  realtimeUrl: string | undefined;
  /** `APP_ORIGIN`: the public origin of this site. */
  appOrigin: string | undefined;
}

/** Outside production these are the local stack's defaults (infra/docker-compose.yml), like the rest of the web config. */
const LOCAL_MEDIA_ORIGIN = "http://localhost:8343";
const LOCAL_REALTIME_URL = "ws://localhost:8180/ws";

export function cspConfigFor(env: CspEnvironment, requestUrl: string, nonce: string, pathname?: string): CspConfig {
  const production = env.nodeEnv === "production";
  const configuredMedia = parseOrigins(env.mediaOrigins);
  const selfOrigin = parseOrigins(env.appOrigin?.trim() || requestUrl)[0] ?? null;
  return {
    nonce,
    development: env.nodeEnv === "development",
    mediaOrigins: configuredMedia.length > 0 || production ? configuredMedia : [LOCAL_MEDIA_ORIGIN],
    realtimeUrl: env.realtimeUrl?.trim() || (production ? null : LOCAL_REALTIME_URL),
    selfOrigin,
    upgradeInsecureRequests: production && selfOrigin?.startsWith("https:") === true,
    classroom: pathname !== undefined && isClassroomPath(pathname),
  };
}

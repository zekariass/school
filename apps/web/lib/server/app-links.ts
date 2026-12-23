/**
 * The two files that let an invitation link (`https://{host}/{language}/invite/{token}`) open the installed app instead of the
 * web page (U-15): `/.well-known/apple-app-site-association` for iOS and `/.well-known/assetlinks.json` for Android. The phone
 * app claims the same links when it is built with `SCHOOL_UNIVERSAL_LINK_HOST` (`apps/mobile/app.config.ts`); both sides must
 * name the same paths, so the path pattern here matches the app's Android intent filter (`/.*\/invite/.*`).
 *
 * The values come from the deployment, never from code:
 *   SCHOOL_WEB_IOS_APP_IDS          comma-separated `<Apple team id>.<bundle id>` (team ids are 10 upper-case letters or digits)
 *   SCHOOL_WEB_ANDROID_PACKAGE      the Android application id
 *   SCHOOL_WEB_ANDROID_CERT_SHA256  comma-separated SHA-256 fingerprints of the signing certificates (`AA:BB:...`, 32 bytes);
 *                                   with Play App Signing, the one shown in the Play Console, plus the upload key if wanted
 * A file whose values are missing or malformed is not served (404), so a wrong value never claims links for the wrong app.
 * Nothing here is secret: both files are public by design.
 */

type Env = Record<string, string | undefined>;

/** The path pattern of an invitation link, any language segment. */
export const INVITE_LINK_PATH = "/*/invite/*";

const IOS_APP_ID = /^[A-Z0-9]{10}\.[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$/;
const ANDROID_PACKAGE = /^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$/;
const SHA256_FINGERPRINT = /^([0-9A-F]{2}:){31}[0-9A-F]{2}$/;

/** A comma-separated list, trimmed and without empty entries; null when an entry is malformed or the list is empty. */
function list(value: string | undefined, valid: RegExp, normalise: (entry: string) => string = (entry) => entry): string[] | null {
  const entries = (value ?? "")
    .split(",")
    .map((entry) => normalise(entry.trim()))
    .filter(Boolean);
  if (entries.length === 0 || !entries.every((entry) => valid.test(entry))) return null;
  return [...new Set(entries)];
}

export interface AppleAppSiteAssociation {
  applinks: { details: { appIDs: string[]; components: { "/": string; comment: string }[] }[] };
}

export function appleAppSiteAssociation(env: Env = process.env): AppleAppSiteAssociation | null {
  const appIDs = list(env.SCHOOL_WEB_IOS_APP_IDS, IOS_APP_ID);
  if (!appIDs) return null;
  return { applinks: { details: [{ appIDs, components: [{ "/": INVITE_LINK_PATH, comment: "Invitation links" }] }] } };
}

export interface AssetLinkStatement {
  relation: string[];
  target: { namespace: "android_app"; package_name: string; sha256_cert_fingerprints: string[] };
}

export function androidAssetLinks(env: Env = process.env): AssetLinkStatement[] | null {
  const packageName = env.SCHOOL_WEB_ANDROID_PACKAGE?.trim() ?? "";
  if (!ANDROID_PACKAGE.test(packageName)) return null;
  const fingerprints = list(env.SCHOOL_WEB_ANDROID_CERT_SHA256, SHA256_FINGERPRINT, (entry) => entry.toUpperCase());
  if (!fingerprints) return null;
  return [
    {
      relation: ["delegate_permission/common.handle_all_urls"],
      target: { namespace: "android_app", package_name: packageName, sha256_cert_fingerprints: fingerprints },
    },
  ];
}

/** The answer of both routes: the JSON with a short public cache, or a bare 404 when the deployment did not configure it. */
export function appLinkResponse(body: unknown): Response {
  if (body === null) return new Response(null, { status: 404, headers: { "cache-control": "no-store" } });
  return Response.json(body, { headers: { "cache-control": "public, max-age=3600" } });
}

/**
 * Response headers of every route (pages, Route Handlers, static files), applied by `next.config.ts` `headers()`. The
 * Content-Security-Policy is not here: it carries a per-request nonce, so `proxy.ts` sets it (lib/server/csp.ts).
 * The edge (infra/deploy/Caddyfile*) sets the same values, so a response never carries two different ones.
 */

export interface HeaderRule {
  source: string;
  headers: { key: string; value: string }[];
}

/** Browser features no page uses. */
const DENIED_FEATURES = ["geolocation", "payment", "usb", "serial", "hid", "browsing-topics"];

/**
 * The camera and the microphone are denied everywhere; a page that needs one names it as `(self)`: the class-code sign-in's
 * QR scanner the camera, the online classroom of a lesson both.
 */
export function permissionsPolicy(camera: "none" | "self", microphone: "none" | "self" = "none"): string {
  return [`camera=${camera === "self" ? "(self)" : "()"}`, `microphone=${microphone === "self" ? "(self)" : "()"}`, ...DENIED_FEATURES.map((f) => `${f}=()`)].join(", ");
}

/** One year; no `preload` (that is a separate, hard-to-undo decision for the domain owner). */
export const HSTS_VALUE = "max-age=31536000; includeSubDomains";

export function securityHeaders(production: boolean): { key: string; value: string }[] {
  return [
    { key: "X-Content-Type-Options", value: "nosniff" },
    { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
    { key: "X-Frame-Options", value: "DENY" },
    { key: "Cross-Origin-Opener-Policy", value: "same-origin" },
    { key: "Cross-Origin-Resource-Policy", value: "same-site" },
    { key: "Permissions-Policy", value: permissionsPolicy("none") },
    // Browsers ignore it over plain http, so it only matters (and is only sent) where the site is served over https.
    ...(production ? [{ key: "Strict-Transport-Security", value: HSTS_VALUE }] : []),
  ];
}

/**
 * Later rules override earlier ones for the same header: every route denies the camera except the class-code sign-in
 * (`/{locale}/student-code`), which scans the QR code a teacher printed (this page only, this origin only), and the camera and the
 * microphone are allowed on the online classroom of a lesson (`/{locale}/tutoring/classroom/{bookingId}`, M46), nowhere else
 * (the page asks the person before anything is switched on). The check of a
 * printed document (`/{locale}/verify/{token}`) carries the document's token in its address: it sends no referrer anywhere
 * and asks search engines to keep it out.
 */
export function securityHeaderRules(production: boolean): HeaderRule[] {
  return [
    { source: "/:path*", headers: securityHeaders(production) },
    { source: "/:locale/student-code", headers: [{ key: "Permissions-Policy", value: permissionsPolicy("self") }] },
    { source: "/:locale/tutoring/classroom/:bookingId", headers: [{ key: "Permissions-Policy", value: permissionsPolicy("self", "self") }] },
    {
      source: "/:locale/verify/:token",
      headers: [
        { key: "Referrer-Policy", value: "no-referrer" },
        { key: "X-Robots-Tag", value: "noindex, nofollow" },
      ],
    },
  ];
}

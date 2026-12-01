/**
 * Content-Security-Policy check of the page shells that `next build` prerendered (run by `npm run build` after
 * `next build`; `node scripts/check-csp-shells.mjs` alone checks the last build).
 *
 * The policy (lib/server/csp.ts) runs an inline script only with the request's nonce or when its hash is listed. A shell is
 * prerendered without a request, so every inline script in it must be one of the listed fixed scripts (lib/shell-scripts.ts,
 * the theme bootstrap of lib/theme.ts). Anything else, typically React streaming in a `<Suspense>` that finished at build
 * time, would be blocked in the browser: wrap that boundary's content in `<PerRequest>` (components/per-request.tsx).
 * External `<script src>` tags are allowed by `'self'` and are not checked here.
 */
import { createHash } from "node:crypto";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { dirname, join, relative } from "node:path";
import { fileURLToPath } from "node:url";
import { REACT_SHELL_TIMING_SCRIPT } from "../lib/shell-scripts.ts";
import { THEME_INIT_SCRIPT } from "../lib/theme.ts";

/** The inline scripts a shell may hold without a nonce: the same list as `INLINE_SCRIPT_HASHES` in lib/server/csp.ts. */
export const ALLOWED_SHELL_SCRIPTS = [THEME_INIT_SCRIPT, REACT_SHELL_TIMING_SCRIPT];

const sha256 = (text) => createHash("sha256").update(text, "utf8").digest("base64");

/** The inline scripts of `html` that would run under the policy only with a nonce it does not have. */
export function unsafeInlineScripts(html, allowed = ALLOWED_SHELL_SCRIPTS) {
  const allowedHashes = new Set(allowed.map(sha256));
  const found = [];
  for (const match of html.matchAll(/<script\b([^>]*)>([\s\S]*?)<\/script>/gi)) {
    const [, attributes, body] = match;
    if (/\ssrc=/i.test(attributes) || /\snonce=/i.test(attributes)) continue;
    // Data blocks are not executed.
    const type = /\stype="([^"]*)"/i.exec(attributes)?.[1]?.toLowerCase();
    if (type && type !== "module" && !type.includes("javascript")) continue;
    if (!allowedHashes.has(sha256(body))) found.push(body.slice(0, 80));
  }
  return found;
}

/**
 * The framework's own fallbacks at the top of the app directory. They answer only requests the proxy does not handle
 * (paths with a file extension, unknown `/api/*` routes), which get no page policy; a 404 or an error of a page under
 * `/{locale}` is rendered per request, with the nonce.
 */
const FRAMEWORK_FALLBACKS = new Set(["_global-error.html", "_not-found.html"]);

function htmlFiles(dir) {
  return readdirSync(dir, { withFileTypes: true, recursive: true })
    .filter((entry) => entry.isFile() && entry.name.endsWith(".html"))
    .filter((entry) => !(entry.parentPath === dir && FRAMEWORK_FALLBACKS.has(entry.name)))
    .map((entry) => join(entry.parentPath, entry.name));
}

function main() {
  const root = join(dirname(fileURLToPath(import.meta.url)), "..");
  const appDir = join(root, ".next", "server", "app");
  if (!existsSync(appDir)) {
    console.error("No build output: run `next build` first.");
    process.exit(2);
  }
  const files = htmlFiles(appDir);
  let failures = 0;
  for (const file of files) {
    const scripts = unsafeInlineScripts(readFileSync(file, "utf8"));
    if (scripts.length === 0) continue;
    failures++;
    console.error(`${relative(root, file)}: ${scripts.length} inline script(s) without a nonce, e.g. ${JSON.stringify(scripts[0])}`);
  }
  if (failures > 0) {
    console.error(
      `\n${failures} prerendered shell(s) hold inline scripts that the Content-Security-Policy blocks. Render the content of the` +
        " <Suspense> that finished at build time per request with <PerRequest> (components/per-request.tsx).",
    );
    process.exit(1);
  }
  console.log(`CSP: ${files.length} prerendered shells checked, every inline script is allowed.`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) main();

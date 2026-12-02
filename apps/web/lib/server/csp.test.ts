import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { describe, expect, it } from "vitest";
import { REACT_SHELL_TIMING_SCRIPT } from "@/lib/shell-scripts";
import { THEME_INIT_SCRIPT } from "@/lib/theme";
import { ALLOWED_SHELL_SCRIPTS, unsafeInlineScripts } from "../../scripts/check-csp-shells.mjs";
import {
  INLINE_SCRIPT_HASHES,
  buildContentSecurityPolicy,
  createNonce,
  cspConfigFor,
  parseOrigins,
  scriptHash,
  websocketOrigin,
  type CspConfig,
} from "./csp";

const PRODUCTION: CspConfig = {
  nonce: "bm9uY2Utb2YtdGhpcy1yZXF1ZXN0",
  development: false,
  mediaOrigins: ["https://acct.r2.cloudflarestorage.com"],
  realtimeUrl: "wss://api.example.org/ws",
  selfOrigin: "https://app.example.org",
  upgradeInsecureRequests: true,
};

/** The policy as a map of directive to its sources. */
function directives(policy: string): Map<string, string[]> {
  return new Map(
    policy.split(";").map((part) => {
      const [name = "", ...sources] = part.trim().split(/\s+/);
      return [name, sources];
    }),
  );
}

describe("the production policy", () => {
  const policy = buildContentSecurityPolicy(PRODUCTION);
  const d = directives(policy);

  it("runs scripts only from this origin, with this request's nonce or a listed hash", () => {
    expect(d.get("script-src")).toEqual(["'self'", `'nonce-${PRODUCTION.nonce}'`, ...INLINE_SCRIPT_HASHES]);
    expect(policy).not.toContain("'unsafe-eval'");
    expect(d.get("script-src")).not.toContain("'unsafe-inline'");
    expect(d.get("script-src")?.some((s) => s.startsWith("'sha256-"))).toBe(true);
  });

  it("forbids framing, plugins, base rewriting and foreign form targets", () => {
    expect(d.get("frame-ancestors")).toEqual(["'none'"]);
    expect(d.get("object-src")).toEqual(["'none'"]);
    expect(d.get("base-uri")).toEqual(["'none'"]);
    expect(d.get("form-action")).toEqual(["'self'"]);
    expect(d.get("frame-src")).toEqual(["'none'"]);
    expect(d.get("default-src")).toEqual(["'self'"]);
    expect(d.has("upgrade-insecure-requests")).toBe(true);
  });

  it("reaches exactly this origin, the object store and the realtime gateway", () => {
    expect(d.get("connect-src")).toEqual(["'self'", "https://acct.r2.cloudflarestorage.com", "wss://api.example.org"]);
    expect(d.get("img-src")).toEqual(["'self'", "data:", "blob:", "https://acct.r2.cloudflarestorage.com"]);
    expect(d.get("media-src")).toEqual(["'self'", "https://acct.r2.cloudflarestorage.com"]);
    expect(d.get("worker-src")).toEqual(["'self'"]);
    expect(d.get("font-src")).toEqual(["'self'"]);
  });

  it("has no wildcard and no scheme-wide source anywhere", () => {
    for (const [, sources] of d) {
      for (const source of sources) {
        expect(source).not.toContain("*");
        expect(["http:", "https:", "ws:", "wss:"]).not.toContain(source);
      }
    }
  });

  it("allows inline styles only for styles", () => {
    expect(d.get("style-src")).toEqual(["'self'", "'unsafe-inline'"]);
    expect([...d].filter(([, sources]) => sources.includes("'unsafe-inline'")).map(([name]) => name)).toEqual([
      "style-src",
    ]);
  });
});

describe("development", () => {
  it("adds eval and the dev server's socket, nothing else", () => {
    const d = directives(
      buildContentSecurityPolicy({
        ...PRODUCTION,
        development: true,
        selfOrigin: "http://localhost:3100",
        upgradeInsecureRequests: false,
      }),
    );
    expect(d.get("script-src")).toContain("'unsafe-eval'");
    expect(d.get("connect-src")).toContain("ws://localhost:3100");
    expect(d.has("upgrade-insecure-requests")).toBe(false);
  });
});

describe("cspConfigFor (the environment)", () => {
  const nonce = "abc";

  it("uses MEDIA_ORIGINS and NEXT_PUBLIC_REALTIME_URL in production, and upgrades only behind https", () => {
    const config = cspConfigFor(
      {
        nodeEnv: "production",
        mediaOrigins: "https://acct.r2.cloudflarestorage.com/bucket/, https://media.example.org",
        realtimeUrl: "wss://api.example.org/ws",
        appOrigin: "https://app.example.org",
      },
      "http://web:3000/en/sign-in",
      nonce,
    );
    expect(config.mediaOrigins).toEqual(["https://acct.r2.cloudflarestorage.com", "https://media.example.org"]);
    expect(config.realtimeUrl).toBe("wss://api.example.org/ws");
    expect(config.development).toBe(false);
    expect(config.upgradeInsecureRequests).toBe(true);
    // without APP_ORIGIN the request decides (a production build tried locally over http keeps working)
    expect(cspConfigFor({ nodeEnv: "production", mediaOrigins: undefined, realtimeUrl: undefined, appOrigin: undefined }, "http://localhost:3131/en", nonce))
      .toMatchObject({ upgradeInsecureRequests: false, mediaOrigins: [], realtimeUrl: null });
  });

  it("falls back to the local stack outside production", () => {
    const config = cspConfigFor({ nodeEnv: "development", mediaOrigins: "", realtimeUrl: "", appOrigin: undefined }, "http://localhost:3100/en", nonce);
    expect(config.mediaOrigins).toEqual(["http://localhost:8343"]);
    expect(config.realtimeUrl).toBe("ws://localhost:8180/ws");
    expect(config.development).toBe(true);
  });
});

describe("origin lists", () => {
  it("keeps origins only: no paths, credentials, wildcards or other schemes", () => {
    expect(
      parseOrigins("https://a.example/x?y, http://localhost:8343, *.example.org, javascript:alert(1), https://u:p@b.example, ftp://c, nonsense"),
    ).toEqual(["https://a.example", "http://localhost:8343"]);
    expect(parseOrigins(undefined)).toEqual([]);
    expect(websocketOrigin("wss://api.example.org/ws?x=1")).toBe("wss://api.example.org");
    expect(websocketOrigin("https://api.example.org/ws")).toBeNull();
  });
});

describe("nonces", () => {
  it("are 128 random bits, new every time, in the form Next.js reads", () => {
    const seen = new Set(Array.from({ length: 50 }, () => createNonce()));
    expect(seen.size).toBe(50);
    for (const nonce of seen) {
      expect(nonce).toMatch(/^[A-Za-z0-9+/]{22}==$/);
      expect(atob(nonce)).toHaveLength(16);
    }
  });
});

describe("the inline scripts of the prerendered shells", () => {
  it("are allowed by the hashes of exactly the scripts the build check accepts", () => {
    expect(ALLOWED_SHELL_SCRIPTS).toEqual([THEME_INIT_SCRIPT, REACT_SHELL_TIMING_SCRIPT]);
    expect(INLINE_SCRIPT_HASHES).toEqual(ALLOWED_SHELL_SCRIPTS.map((s: string) => scriptHash(s)));
  });

  it("match what the bundled react-dom writes", () => {
    const require = createRequire(import.meta.url);
    const fizz = readFileSync(
      require.resolve("next/dist/compiled/react-dom/cjs/react-dom-server.edge.production.js"),
      "utf8",
    );
    expect(fizz).toContain(JSON.stringify(REACT_SHELL_TIMING_SCRIPT));
  });

  it("the build check flags any other inline script without a nonce", () => {
    const html = [
      `<script>${THEME_INIT_SCRIPT}</script>`,
      `<script>${REACT_SHELL_TIMING_SCRIPT}</script>`,
      `<script nonce="abc">self.__next_f.push([1,"x"])</script>`,
      `<script src="/_next/static/chunks/a.js" async=""></script>`,
      `<script type="application/json">{"a":1}</script>`,
    ].join("");
    expect(unsafeInlineScripts(html)).toEqual([]);
    expect(unsafeInlineScripts(`${html}<script>$RC("B:1","S:1")</script>`)).toEqual(['$RC("B:1","S:1")']);
  });
});

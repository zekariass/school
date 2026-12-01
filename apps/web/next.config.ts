import path from "node:path";

import type { NextConfig } from "next";
import createNextIntlPlugin from "next-intl/plugin";
import { securityHeaderRules } from "./lib/security-headers";

const withNextIntl = createNextIntlPlugin("./i18n/request.ts");

const nextConfig: NextConfig = {
  // Self-contained server bundle for the container image (apps/web/Dockerfile).
  // Trace from the monorepo root so the source-only @school/* workspace
  // packages and hoisted node_modules are included in the standalone output.
  output: "standalone",
  outputFileTracingRoot: path.join(import.meta.dirname, "../.."),
  cacheComponents: true,
  partialPrefetching: true,
  turbopack: {
    rules: {
      "*.css": {
        loaders: ["@tailwindcss/turbopack"],
        as: "*.css",
      },
    },
  },
  // No `X-Powered-By: Next.js`.
  poweredByHeader: false,
  async headers() {
    // Security headers of every route (lib/security-headers.ts); the CSP is per request, in proxy.ts.
    return securityHeaderRules(process.env.NODE_ENV === "production");
  },
};

export default withNextIntl(nextConfig);

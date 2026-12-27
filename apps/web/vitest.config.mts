import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";

export default defineConfig({
  resolve: {
    alias: {
      "@": fileURLToPath(new URL(".", import.meta.url)),
      // next/font needs Next's compiler; tests get a stand-in with the same shape.
      "next/font/google": fileURLToPath(new URL("./test/next-font-google.ts", import.meta.url)),
    },
  },
  test: {
    environment: "node",
    // `.test.tsx` renders components to static markup with react-dom/server (no DOM needed).
    include: ["**/*.test.ts", "**/*.test.tsx"],
    exclude: ["node_modules/**", ".next/**"],
  },
});

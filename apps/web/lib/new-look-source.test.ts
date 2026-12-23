import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";

/**
 * A source scan for the soft look: no screen brings back shadows or hover lifts, and no radius goes past the scale (28 px,
 * `rounded-2xl`; no `rounded-3xl`, no arbitrary radii except the printed ID card). Capsules (`rounded-full`) are the soft
 * look's buttons, chips, tags and avatars, so they are allowed everywhere.
 */

const root = join(fileURLToPath(new URL(".", import.meta.url)), "..");

function sourceFiles(dir: string, out: string[] = []): string[] {
  for (const name of readdirSync(dir)) {
    if (name === "node_modules" || name === ".next") continue;
    const path = join(dir, name);
    if (statSync(path).isDirectory()) sourceFiles(path, out);
    else if (name.endsWith(".tsx") && !name.includes(".test.")) out.push(path);
  }
  return out;
}

/** The printed ID card is a physical card in millimetres. */
const PRINT_ALLOWED = new Set(["components/idcards/id-card-face.tsx"]);

const files = [...sourceFiles(join(root, "components")), ...sourceFiles(join(root, "app"))].map((path) => ({ path, rel: relative(root, path).split("\\").join("/") }));

function findings(pattern: RegExp, allowed: Set<string> = new Set()): string[] {
  const found: string[] = [];
  for (const { path, rel } of files) {
    if (allowed.has(rel)) continue;
    readFileSync(path, "utf8")
      .split("\n")
      .forEach((line, index) => {
        if (pattern.test(line)) found.push(`${rel}:${index + 1}`);
      });
  }
  return found;
}

describe("the screens keep the soft look", () => {
  it("has no shadow", () => {
    expect(findings(/\bshadow-(xs|sm|md|lg|xl|2xl)\b/)).toEqual([]);
  });

  it("has no hover lift or scale", () => {
    expect(findings(/\b(group-)?hover:(-?translate-y-|scale-)/)).toEqual([]);
  });

  it("has no radius above 28 px", () => {
    expect(findings(/\brounded-([a-z]{1,2}-)?3xl\b/)).toEqual([]);
    expect(findings(/\brounded-\[/, PRINT_ALLOWED)).toEqual([]);
  });
});

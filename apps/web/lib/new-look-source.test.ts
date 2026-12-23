import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";

/**
 * A source scan for the new look (phase 3b): no screen brings back the old surfaces. It reads every `.tsx` under
 * `components/` and `app/` (tests excluded) and fails with `file:line` for a shadow, a hover lift, a radius above 12 px
 * (`rounded-2xl`, `rounded-3xl`, arbitrary radii) and a `rounded-xl` that is not one of the allowed 12 px cases (the
 * dialog, and the avatars from 56 px). Circles stay allowed (avatars of the old kind are gone, but counters, dots and
 * step numerals are circles) and are not scanned here.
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

/** Files where `rounded-xl` (12 px) is the design's radius: the dialog and the avatars from 56 px. */
const XL_ALLOWED = new Set(["components/ui/dialog.tsx", "components/feed/author.tsx", "components/feed/story-strip.tsx", "components/school/student-avatar.tsx", "components/account/account-view.tsx"]);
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

describe("the screens keep the new look", () => {
  it("has no shadow", () => {
    expect(findings(/\bshadow-(xs|sm|md|lg|xl|2xl)\b/)).toEqual([]);
  });

  it("has no hover lift or scale", () => {
    expect(findings(/\b(group-)?hover:(-?translate-y-|scale-)/)).toEqual([]);
  });

  it("has no radius above 12 px", () => {
    expect(findings(/\brounded-([a-z]{1,2}-)?(2xl|3xl)\b/)).toEqual([]);
    expect(findings(/\brounded-\[/, PRINT_ALLOWED)).toEqual([]);
  });

  it("uses a 12 px radius only on the dialog and on avatars from 56 px", () => {
    expect(findings(/\brounded-([a-z]{1,2}-)?xl\b/, XL_ALLOWED)).toEqual([]);
  });
});

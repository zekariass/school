import { readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { routing } from "@/i18n/routing";
import { documentPath } from "./document-path";

describe("the address of a page loaded as a whole document", () => {
  it("puts the language first and keeps a query of plain strings", () => {
    expect(documentPath("/student-code", "en")).toBe("/en/student-code");
    expect(documentPath({ pathname: "/tutoring/classroom/abc" }, "am")).toBe("/am/tutoring/classroom/abc");
    expect(documentPath({ pathname: "/tutor/lessons" }, "en")).toBe("/en/tutor/lessons");
    expect(documentPath({ pathname: "/tutoring/classroom/abc", query: { host: "1" } }, "en")).toBe("/en/tutoring/classroom/abc?host=1");
    expect(documentPath({ pathname: "/tutoring/classroom/abc", query: { watch: "1", host: "1" } }, "en")).toBe("/en/tutoring/classroom/abc?watch=1&host=1");
    expect(documentPath("/", "en")).toBe("/en");
  });

  it("assumes the routing always prefixes the language (a change of the routing must change it on purpose)", () => {
    expect(routing.localePrefix).toBe("always");
  });
});

/**
 * The CSP and the Permissions-Policy are headers of a document, and a client-side navigation keeps the headers of the page the
 * person came from. So the pages whose policy is wider than the rest (the class-code sign-in: camera; the online classroom:
 * camera, microphone and the provider's origins) must be reached, and left, by whole document loads. A source canary.
 */
describe("pages with their own policy are never reached by a client-side navigation", () => {
  const WEB = join(import.meta.dirname, "..");
  const read = (...parts: string[]) =>
    readFileSync(join(WEB, ...parts), "utf8")
      .replace(/\/\*[\s\S]*?\*\//g, "")
      .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");

  it("links to the class-code sign-in with DocumentLink from the sign-in page, the landing page's picker and its footer", () => {
    for (const file of [["app", "[locale]", "(auth)", "sign-in", "sign-in-form.tsx"], ["components", "marketing", "marketing-footer.tsx"]]) {
      const source = read(...file);
      expect(source, file.join("/")).toMatch(/<DocumentLink href="\/student-code"/);
      expect(source, file.join("/")).not.toMatch(/<Link href="\/student-code"/);
    }
    const picker = read("components", "marketing", "role-picker.tsx");
    expect(picker).toContain('href === "/student-code" ? DocumentLink : Link');
  });

  it("enters and leaves the classroom with DocumentLink and a document load, never Link or the router", () => {
    for (const file of [["components", "lessons", "lesson-actions.tsx"], ["components", "lessons", "classroom-view.tsx"]]) {
      const source = read(...file);
      expect(source, file.join("/")).not.toMatch(/from "@\/i18n\/navigation"/);
      expect(source, file.join("/")).not.toMatch(/useRouter|router\.(push|replace)/);
      expect(source, file.join("/")).not.toMatch(/\bhref=\{?[`"][^`"]*classroom/);
    }
    expect(read("components", "lessons", "lesson-actions.tsx")).toMatch(/<DocumentLink href=\{classroomLink\(/);
    expect(read("components", "lessons", "classroom-view.tsx")).toMatch(/load\(group \? backAfterGroupRoom\(seatIsHost\) : backAfterClassroom\(seatIsHost\)\)/);
  });

  it("has no other link to either page that goes through the client router", () => {
    // Every file of the app that names one of the two addresses in a link: the client `Link` is not allowed there.
    const offenders: string[] = [];
    const scan = (dir: string) => {
      for (const entry of readdirSync(join(WEB, dir)).filter((name) => name !== "node_modules" && name !== ".next")) {
        const path = join(dir, entry);
        if (statSync(join(WEB, path)).isDirectory()) scan(path);
        else if (/\.tsx$/.test(entry) && !/\.test\./.test(entry)) {
          const source = read(...path.split("/"));
          if (/<Link\b[^>]*href=\{?[`"][^`"]*(\/student-code|\/tutoring\/classroom)/.test(source)) offenders.push(path);
        }
      }
    };
    scan("components");
    scan("app");
    expect(offenders).toEqual([]);
  });
});

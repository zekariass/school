import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the exam screens: what they handle (a paper, a child's answers, access codes, device keys,
 * solutions) never reaches the address, the title, a log or a toast; the only storage is the device key; and the student's side
 * never touches the teacher's, nor anything that says what is right.
 */
const WEB = join(import.meta.dirname, "..", "..");

function files(dir: string, out: string[] = []): string[] {
  for (const name of readdirSync(dir)) {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) files(path, out);
    else if (/\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name)) out.push(path);
  }
  return out;
}

const PAGES = files(join(WEB, "app", "[locale]", "(app)", "exams"));
const STUDENT = [...files(join(WEB, "components", "exams", "student")), ...files(join(WEB, "lib", "exams", "student")), ...PAGES];
const STAFF = [...files(join(WEB, "components", "exams", "staff")), ...files(join(WEB, "lib", "exams", "staff"))];
const ALL = [...STUDENT, ...STAFF];

/** The source without comments. */
const read = (path: string) =>
  readFileSync(path, "utf8")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/(^|[^:"'`])\/\/.*$/gm, "$1");
const name = (path: string) => relative(WEB, path);

/** The source of every call `callee(...)`, found by balancing the brackets. */
function calls(source: string, callee: string): string[] {
  const out: string[] = [];
  let from = 0;
  for (;;) {
    const start = source.indexOf(`${callee}(`, from);
    if (start < 0) return out;
    let depth = 0;
    let end = start + callee.length;
    for (; end < source.length; end++) {
      if (source[end] === "(") depth++;
      else if (source[end] === ")" && --depth === 0) break;
    }
    out.push(source.slice(start, end + 1));
    from = end;
  }
}

describe("what the exam screens never do", () => {
  it.each([
    ["keep anything in lasting browser storage", /localStorage|indexedDB|document\.cookie|useLocalStorageValue/],
    ["read or write the query string, the hash or the history", /useSearchParams|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["write an inline script", /<script|next\/script/],
  ])("does not %s", (_what, pattern) => {
    for (const path of ALL) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("uses sessionStorage in one place, for the device key only", () => {
    expect(ALL.filter((path) => /sessionStorage/.test(read(path))).map(name)).toEqual(["lib/exams/student/device-keys.ts"]);
    expect(ALL.filter((path) => /setItem\(/.test(read(path))).map(name)).toEqual(["lib/exams/student/device-key.ts"]);
    expect(calls(read(join(WEB, "lib", "exams", "student", "device-key.ts")), "storage.setItem")).toEqual(["storage.setItem(name, key)"]);
  });

  it("toasts only fixed sentences from the catalog", () => {
    for (const path of ALL) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/toast\.(error|warning|message)/);
      for (const call of calls(source, "toast.success")) expect(call, name(path)).toMatch(/^toast\.success\(t\(/);
    }
  });

  it("navigates only to paths made of ids, from pages with fixed titles", () => {
    for (const path of ALL) for (const call of calls(read(path), "router.push")) expect(call, name(path)).toBe("router.push(STUDENT_EXAMS)");
    for (const match of read(join(WEB, "lib", "exams", "student", "paths.ts")).matchAll(/\$\{([^}]*)\}/g)) expect(match[1]).toMatch(/^[A-Za-z]*Id$/);
    expect(PAGES).toHaveLength(2);
    for (const path of PAGES) {
      const source = read(path);
      expect(source, name(path)).toMatch(/export async function generateMetadata\(\)/);
      for (const id of ["schoolId", "sittingId"].filter((i) => path.includes(`[${i}]`))) expect(source, name(path)).toContain(`isUuid(${id})`);
    }
  });
});

describe("the student's side", () => {
  it("imports nothing of the teacher's", () => {
    for (const path of STUDENT) expect(read(path), name(path)).not.toMatch(/exams\/staff|quizzes\/staff|from "\.\.\/staff|components\/grading\//);
  });

  it("names nothing that says what is right", () => {
    for (const path of STUDENT) expect(read(path), name(path)).not.toMatch(/correctAnswer|explanation|acceptedAnswers|isCorrect|\.correct\b|pointsAwarded|\bscore\b|maxScore|\/review"/);
  });

  it("asks only the six exam calls and the capability read, and never puts the paper or an answer into the query cache", () => {
    const queries = read(join(WEB, "lib", "exams", "student", "queries.ts"));
    const paths = [...queries.matchAll(/"(\/api\/v1[^"]*)"/g)].map((match) => match[1]);
    expect(paths).toHaveLength(7);
    for (const path of paths) expect(path).toMatch(/^\/api\/v1\/schools\/\{schoolId\}\/exams($|\/capabilities$|\/\{sittingId\}\/(start|paper|answers|submit|signals)$)/);
    expect(queries).not.toContain("Idempotency-Key");
    for (const path of STUDENT) {
      const source = read(path);
      for (const callee of ["useQuery", "useInfiniteQuery", "useQueries"]) {
        for (const call of calls(source, callee)) {
          expect(call, name(path)).toMatch(/fetchExamCards|fetchExamCapabilities/);
          expect(call, name(path)).toMatch(/gcTime/);
        }
      }
      expect(source, name(path)).not.toMatch(/useMutation|setQueryData/);
    }
  });

  it("never reads the computer's date", () => {
    for (const path of STUDENT) expect(read(path), name(path)).not.toMatch(/Date\.now\(|new Date\(\)/);
  });
});

describe("what the teacher's side keeps", () => {
  it("reads a bank question, extra time and a timeline with gcTime 0, and gives every mutation gcTime 0", () => {
    const secret: [string, string[]][] = [
      [join(WEB, "components", "exams", "staff", "use-banks.ts"), ["exk.question("]],
      [join(WEB, "components", "exams", "staff", "use-sitting.ts"), ["exk.accommodations", "exk.timeline"]],
    ];
    for (const [path, keys] of secret) {
      const queries = calls(read(path), "useQuery");
      for (const key of keys) expect(queries.find((q) => q.includes(key)), key).toContain("gcTime: EXAM_SECRET_GC_MS");
    }
    for (const path of STAFF) {
      const source = read(path);
      for (const callee of ["useQuery", "useInfiniteQuery"]) for (const call of calls(source, callee)) expect(call, name(path)).toMatch(/gcTime/);
      for (const call of calls(source, "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
    }
  });

  it("keeps the access code out of the cache and sends it no Idempotency-Key", () => {
    const view = read(join(WEB, "components", "exams", "staff", "access-code.tsx"));
    expect(view).toContain("setCode((await newAccessCode(schoolId, classId, quizId)).code)");
    const queries = read(join(WEB, "lib", "exams", "staff", "sitting-queries.ts"));
    expect(queries.split("Idempotency-Key").length - 1).toBe(1);
    expect(queries.slice(queries.indexOf("export const newAccessCode"), queries.indexOf("export const removeAccessCode"))).not.toContain("Idempotency-Key");
  });
});

const FAMILY = [
  ...files(join(WEB, "components", "exams", "family")),
  ...files(join(WEB, "lib", "exams", "family")),
  ...files(join(WEB, "app", "[locale]", "(app)", "family", "exams")),
];

describe("a guardian's exam list (M42 follow-up)", () => {
  it("is found", () => {
    expect(FAMILY.length).toBeGreaterThanOrEqual(5);
  });

  it.each([
    ["keep anything in browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie/],
    ["read the query string or the history", /useSearchParams|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["toast", /toast\./],
    ["write something", /useMutation|setQueryData|Idempotency-Key|\.(POST|PUT|PATCH|DELETE)\(/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML|<script|next\/script/],
  ])("does not %s", (_what, pattern) => {
    for (const path of FAMILY) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("imports nothing of the teacher's or the student's side, and names nothing that says what is right", () => {
    for (const path of FAMILY) {
      expect(read(path), name(path)).not.toMatch(/exams\/staff|exams\/student|quizzes\/staff|components\/grading\//);
      expect(read(path), name(path)).not.toMatch(/correctAnswer|explanation|acceptedAnswers|isCorrect|pointsAwarded|\bscore\b|maxScore|accessCode|deviceKey/);
    }
  });

  it("asks one call, keeps the answer in memory for a few minutes, and puts only ids in a path", () => {
    const queries = read(join(WEB, "lib", "exams", "family", "queries.ts"));
    expect([...queries.matchAll(/"(\/api\/v1[^"]*)"/g)].map((m) => m[1])).toEqual(["/api/v1/schools/{schoolId}/exams/family"]);
    for (const path of FAMILY) {
      for (const callee of ["useQuery", "useInfiniteQuery", "useQueries"]) {
        for (const call of calls(read(path), callee).filter((c) => c.includes("fetchFamilyExams"))) expect(call, name(path)).toMatch(/gcTime/);
      }
    }
    for (const match of read(join(WEB, "lib", "exams", "family", "model.ts")).matchAll(/\$\{([^}]*)\}/g)) expect(match[1]).toMatch(/^[A-Za-z]*Id$/);
    for (const path of FAMILY.filter((p) => p.includes("[studentId]"))) expect(read(path), name(path)).toContain("isUuid(studentId)");
  });
});

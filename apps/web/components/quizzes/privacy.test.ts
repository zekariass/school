import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { describe, expect, it } from "vitest";

/**
 * A canary over the source of the quiz screens. Two things: what they handle (questions, a child's answers and marks, keys)
 * never reaches storage, the address, the title, a toast or a log; and the student's side never touches the teacher's, nor
 * anything that says what is right except the review the API releases.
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

const PAGES = files(join(WEB, "app", "[locale]", "(app)", "quizzes"));
const SCREENS = [...files(join(WEB, "components", "quizzes")), ...files(join(WEB, "lib", "quizzes")), ...PAGES];
const STUDENT = [...files(join(WEB, "components", "quizzes", "student")), ...files(join(WEB, "lib", "quizzes", "student")), ...PAGES];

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

describe("what the quiz screens never do", () => {
  it.each([
    ["use browser storage", /localStorage|sessionStorage|indexedDB|document\.cookie|useLocalStorageValue/],
    ["read or write the query string or the hash", /useSearchParams|window\.history|location\.(search|hash)|searchParams/],
    ["change the page title", /document\.title/],
    ["log", /console\.(log|info|warn|error|debug)|\bdebugger\b/],
    ["use an unsafe HTML sink", /dangerouslySetInnerHTML|innerHTML/],
    ["turn text into links", /linkify|PlainText|autolink/],
    ["write an inline script", /<script|next\/script/],
  ])("does not %s", (_what, pattern) => {
    for (const path of SCREENS) expect(read(path), name(path)).not.toMatch(pattern);
  });

  it("toasts only fixed sentences from the catalog", () => {
    for (const path of SCREENS) {
      const source = read(path);
      expect(source, name(path)).not.toMatch(/toast\.(error|warning|message)/);
      for (const call of calls(source, "toast.success")) expect(call, name(path)).toMatch(/^toast\.success\(t\(/);
    }
  });

  it("navigates only to paths made of ids", () => {
    for (const path of SCREENS) {
      for (const call of calls(read(path), "router.push")) expect(call, name(path)).toBe("router.push(quizAttemptPath(schoolId, quizId, attemptId))");
    }
    for (const match of read(join(WEB, "lib", "quizzes", "paths.ts")).matchAll(/\$\{([^}]*)\}/g)) expect(match[1]).toMatch(/^[A-Za-z]*Id$/);
  });

  it("gives the pages a fixed title and checks every id from the address", () => {
    expect(PAGES).toHaveLength(3);
    for (const path of PAGES) {
      const source = read(path);
      expect(source, name(path)).toMatch(/export async function generateMetadata\(\)/);
      for (const id of ["schoolId", "quizId", "attemptId"].filter((i) => path.includes(`[${i}]`))) expect(source, `${name(path)} ${id}`).toContain(`isUuid(${id})`);
    }
  });

  it("sends an Idempotency-Key only when a quiz is created", () => {
    expect(read(join(WEB, "lib", "quizzes", "staff", "queries.ts")).split("Idempotency-Key").length - 1).toBe(1);
    expect(read(join(WEB, "lib", "quizzes", "student", "queries.ts"))).not.toContain("Idempotency-Key");
  });
});

describe("what is read is kept briefly, and what holds keys or a paper not at all", () => {
  it("keeps every query under the quizzes root", () => {
    const keys = read(join(WEB, "lib", "quizzes", "keys.ts"));
    for (const match of keys.matchAll(/=>\s*\[("[^"]*")/g)) expect(match[1]).toBe('"quizzes"');
    expect(keys).toContain("QUIZ_SECRET_GC_MS = 0");
  });

  it("reads the teacher's quiz and attempt, the paper and the review with gcTime 0", () => {
    const secret: [string, string[]][] = [
      [join(WEB, "components", "quizzes", "staff", "use-quizzes.ts"), ["qzk.detail", "qzk.attempt("]],
      [join(WEB, "components", "quizzes", "student", "use-student-quizzes.ts"), ["qzk.paper", "qzk.review"]],
    ];
    for (const [path, keys] of secret) {
      const queries = calls(read(path), "useQuery");
      for (const key of keys) expect(queries.find((q) => q.includes(key)), key).toContain("gcTime: QUIZ_SECRET_GC_MS");
    }
  });

  it("gives every query a gcTime and every mutation gcTime 0, and writes no keyed answer into the cache", () => {
    for (const path of SCREENS) {
      const source = read(path);
      for (const callee of ["useQuery", "useInfiniteQuery", "useQueries"]) for (const call of calls(source, callee)) expect(call, name(path)).toMatch(/gcTime/);
      for (const call of calls(source, "useMutation")) expect(call, name(path)).toMatch(/gcTime: 0/);
      // The one write into the cache is the student's own handed-in attempt.
      for (const call of calls(source, "setQueryData")) expect(call, name(path)).toMatch(/^setQueryData\(paperKey,/);
    }
  });
});

describe("the student's side", () => {
  const REVIEW = ["review-view.tsx"];

  it("imports nothing of the teacher's", () => {
    for (const path of STUDENT) expect(read(path), name(path)).not.toMatch(/quizzes\/staff|from "\.\.\/staff|from "\.\/staff|components\/grading\//);
  });

  it("names the right answer, the explanation and the verdict only on the review", () => {
    for (const path of STUDENT.filter((p) => !REVIEW.some((r) => p.endsWith(r)))) {
      expect(read(path), name(path)).not.toMatch(/correctAnswer|explanation|acceptedAnswers|isCorrect|\.correct\b|\.key\.(optionId|pairs|order)|pointsAwarded|\bscore\b|maxScore/);
    }
  });

  it("works no score out itself: nothing is summed or compared with a right answer", () => {
    for (const path of STUDENT) expect(read(path), name(path)).not.toMatch(/\.reduce\(|yourAnswer\s*[!=]==|[!=]==\s*\w*\.?correctAnswer/);
  });

  it("asks only the student's own endpoints", () => {
    const queries = read(join(WEB, "lib", "quizzes", "student", "queries.ts"));
    for (const match of queries.matchAll(/"(\/api\/v1[^"]*)"/g)) expect(match[1]).toMatch(/^\/api\/v1\/schools\/\{schoolId\}\/quizzes($|\/)/);
  });
});

describe("a guardian's page for the released answers (M42 follow-up 2)", () => {
  const FAMILY = [
    ...files(join(WEB, "components", "quizzes", "family")),
    ...files(join(WEB, "lib", "quizzes", "family")),
    ...files(join(WEB, "app", "[locale]", "(app)", "family", "quizzes")),
  ];

  it("is found and imports nothing of the teacher's", () => {
    expect(FAMILY.length).toBeGreaterThanOrEqual(3);
    for (const path of FAMILY) expect(read(path), name(path)).not.toMatch(/quizzes\/staff|exams\/staff|components\/grading\//);
  });

  it("names nothing that says what is right: it hands the API's review to the review view", () => {
    for (const path of FAMILY) expect(read(path), name(path)).not.toMatch(/correctAnswer|explanation|acceptedAnswers|isCorrect|\.correct\b|pointsAwarded|\bscore\b|maxScore|\.reduce\(/);
  });

  it("asks one read and keeps it with gcTime 0, never refetched on focus", () => {
    const queries = read(join(WEB, "lib", "quizzes", "family", "queries.ts"));
    expect([...queries.matchAll(/"(\/api\/v1[^"]*)"/g)].map((m) => m[1])).toEqual(["/api/v1/schools/{schoolId}/quizzes/{quizId}/review"]);
    expect(queries).not.toMatch(/Idempotency-Key|\.(POST|PUT|PATCH|DELETE)\(/);
    const screen = read(join(WEB, "components", "quizzes", "family", "child-review.tsx"));
    for (const call of calls(screen, "useQuery")) {
      expect(call).toContain("gcTime: QUIZ_SECRET_GC_MS");
      expect(call).toContain("refetchOnWindowFocus: false");
    }
  });

  it("gives the page a fixed title and checks all three ids", () => {
    const pages = FAMILY.filter((p) => p.endsWith("page.tsx"));
    expect(pages).toHaveLength(1);
    const source = read(pages[0]!);
    expect(source).toMatch(/export async function generateMetadata\(\)/);
    for (const id of ["studentId", "schoolId", "quizId"]) expect(source).toContain(`isUuid(${id})`);
  });
});

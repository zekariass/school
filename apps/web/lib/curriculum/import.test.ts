import { describe, expect, it } from "vitest";
import { checkImportFile, csvTemplate, summarizeImport, textDigest } from "./import";
import type { ImportReport } from "./types";

const tally = (created = 0, updated = 0, unchanged = 0) => ({ created, updated, unchanged });

const report = (over: Partial<ImportReport> = {}): ImportReport => ({
  committed: false,
  dryRun: true,
  fileSha256: "abc",
  levels: tally(2, 0, 0),
  subjects: tally(1, 0, 1),
  topics: tally(3, 1, 0),
  objectives: tally(10, 2, 5),
  problemCount: 0,
  problems: [],
  rowCount: 25,
  ...over,
});

describe("checkImportFile", () => {
  it("accepts a CSV of a reasonable size", () => {
    expect(checkImportFile({ name: "syllabus.csv", size: 2048 })).toBeNull();
    expect(checkImportFile({ name: "SYLLABUS.CSV", size: 10 * 1024 * 1024 })).toBeNull();
    expect(checkImportFile({ name: "data.tsv", size: 1 })).toBeNull();
  });

  it("refuses an empty file, one over 10 MB and another kind of file", () => {
    expect(checkImportFile({ name: "a.csv", size: 0 })).toBe("empty");
    expect(checkImportFile({ name: "a.csv", size: 10 * 1024 * 1024 + 1 })).toBe("tooLarge");
    expect(checkImportFile({ name: "a.xlsx", size: 100 })).toBe("notCsv");
  });
});

describe("summarizeImport", () => {
  it("sums the four kinds of row", () => {
    expect(summarizeImport(report())).toMatchObject({ created: 16, updated: 3, unchanged: 6, rows: 25, problems: 0, listed: 0, unlisted: 0, clean: true, committed: false });
  });

  it("says how many problems the list does not show", () => {
    const problems = Array.from({ length: 200 }, (_, line) => ({ code: "import.row.x", line: line + 2, message: "m" }));
    expect(summarizeImport(report({ problemCount: 250, problems }))).toMatchObject({ problems: 250, listed: 200, unlisted: 50, clean: false });
  });

  it("reports a commit", () => {
    expect(summarizeImport(report({ committed: true, dryRun: false })).committed).toBe(true);
  });
});

describe("csvTemplate", () => {
  it("has the columns the importer reads, one label column per language, and one row of each kind", () => {
    const lines = csvTemplate(["en", "am"]).trim().split("\r\n");
    expect(lines[0]).toBe("type,code,parent_code,subject_code,level_code,sequence,label_en,label_am,objective_type,standard_reference,age_min,age_max");
    expect(lines.slice(1).map((l) => l.split(",")[0])).toEqual(["LEVEL", "SUBJECT", "TOPIC", "OBJECTIVE"]);
    for (const line of lines) expect(line.split(",")).toHaveLength(12);
  });
});

describe("textDigest", () => {
  it("is the same for the same text and differs when the text changes", async () => {
    const a = await textDigest("type,code\nLEVEL,L1\n");
    const b = await textDigest("type,code\nLEVEL,L1\n");
    const c = await textDigest("type,code\nLEVEL,L2\n");
    expect(a).toBe(b);
    expect(a).not.toBe(c);
    expect(a).toMatch(/^[0-9a-f]{64}$/);
  });
});

import { LIMITS, type ImportReport } from "./types";

/**
 * The CSV import, client side. The file's text is read in the browser, goes to the API in one call and is dropped: only the
 * file's name and size are kept in the screen's state to say what was chosen. The API reads the file (UTF-8, a BOM is
 * removed, comma, semicolon or tab, at most 10 MB), reports row problems as codes with a line and a message in the
 * reader's language, and writes only on a commit with no problem.
 */
export type ImportFileProblem = "empty" | "tooLarge" | "notCsv";

export function checkImportFile(file: { name: string; size: number }): ImportFileProblem | null {
  if (file.size === 0) return "empty";
  if (file.size > LIMITS.importBytes) return "tooLarge";
  if (!/\.(csv|tsv|txt)$/i.test(file.name)) return "notCsv";
  return null;
}

export interface ReportSummary {
  created: number;
  updated: number;
  unchanged: number;
  /** Rows named by the file (every kind). */
  rows: number;
  /** How many problems there are and how many of them the API listed. */
  problems: number;
  listed: number;
  /** Problems the list does not show (the API lists at most 200). */
  unlisted: number;
  /** True when nothing is wrong, so a commit would write. */
  clean: boolean;
  committed: boolean;
}

/** The counts of a report, summed over the four kinds of row. A pure function with a test (like `summarizeReport` elsewhere). */
export function summarizeImport(report: ImportReport): ReportSummary {
  const tallies = [report.levels, report.subjects, report.topics, report.objectives];
  const sum = (key: "created" | "updated" | "unchanged") => tallies.reduce((n, t) => n + (t?.[key] ?? 0), 0);
  return {
    created: sum("created"),
    updated: sum("updated"),
    unchanged: sum("unchanged"),
    rows: report.rowCount,
    problems: report.problemCount,
    listed: report.problems.length,
    unlisted: Math.max(0, report.problemCount - report.problems.length),
    clean: report.problemCount === 0,
    committed: report.committed,
  };
}

/**
 * A fingerprint of the text (SHA-256, hex) used only to see that the file did not change between the check and the commit; it
 * is compared in the browser and goes nowhere. Null where the browser has no `crypto.subtle` (plain http): the commit then
 * relies on the API's own report.
 */
export async function textDigest(text: string): Promise<string | null> {
  const subtle = globalThis.crypto?.subtle;
  if (!subtle) return null;
  const bytes = await subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(bytes)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

/** The kinds of row, in the order the report shows them. */
export const IMPORT_KINDS = ["levels", "subjects", "topics", "objectives"] as const;
export type ImportKind = (typeof IMPORT_KINDS)[number];

/** A short template the editor can download: the columns the importer reads and one invented example of each kind. */
export function csvTemplate(languages: readonly string[]): string {
  const labels = languages.map((l) => `label_${l}`);
  const header = ["type", "code", "parent_code", "subject_code", "level_code", "sequence", ...labels, "objective_type", "standard_reference", "age_min", "age_max"];
  const text = (value: string) => languages.map(() => value);
  const rows = [
    ["LEVEL", "L1", "", "", "", "1", ...text("Level 1"), "", "", "6", "7"],
    ["SUBJECT", "SUB1", "", "", "", "", ...text("Subject 1"), "", "", "", ""],
    ["TOPIC", "T1", "", "SUB1", "L1", "1", ...text("Topic 1"), "", "", "", ""],
    ["OBJECTIVE", "O1", "T1", "", "", "1", ...text("An objective"), "OBJECTIVE", "", "", ""],
  ];
  return [header, ...rows].map((row) => row.map(csvCell).join(",")).join("\r\n") + "\r\n";
}

function csvCell(value: string): string {
  return /[",\r\n]/.test(value) ? `"${value.replace(/"/g, '""')}"` : value;
}

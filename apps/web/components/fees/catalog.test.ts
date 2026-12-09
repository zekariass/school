import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { messages } from "@school/i18n";
import { describe, expect, it } from "vitest";
import {
  BILLING_CYCLES,
  CANCEL_REASONS,
  CASH_ABSENCE_REASONS,
  CASH_DIFFERENCE_REASONS,
  CASH_REJECTION_REASONS,
  CASH_SESSION_STATUSES,
  CREDIT_APPLICATION_STATUSES,
  CREDIT_KINDS,
  CREDIT_RETURN_METHODS,
  CREDIT_RETURN_STATUSES,
  DISCOUNT_REASONS,
  FEE_CATEGORIES,
  FEE_ROLES,
  INVOICE_STATUSES,
  MANUAL_STATUSES,
  RECEIPT_METHODS,
  RECEIPT_STATUSES,
  REJECTION_REASONS,
  VOID_REASONS,
} from "@/lib/fees/queries";
import { CREDIT_REJECTIONS, CREDIT_VOIDS } from "@/lib/fees/credit";
import { AGE_BUCKETS, CASH_KINDS, CASH_STATUSES, MOVEMENT_KINDS, REPORT_KINDS } from "@/lib/fees/reports";

/**
 * The fee screens fail quietly when a catalog key is missing (production shows nothing for a key no catalog has), so this
 * reads every `components/fees/*.tsx` and checks each literal `t("key")` against both catalogs, the dynamic keys against
 * their parent object, and each closed list the screens enumerate (cycles, categories, reasons, statuses, roles).
 */
const dir = fileURLToPath(new URL(".", import.meta.url));
const files = readdirSync(dir).filter((name) => name.endsWith(".tsx") && !name.includes(".test."));

type Tree = { [key: string]: string | Tree };
const catalogs: Record<string, Tree> = { en: messages.en as Tree, am: messages.am as Tree };

function lookup(tree: Tree, path: string): string | Tree | undefined {
  let node: string | Tree | undefined = tree;
  for (const part of path.split(".")) {
    if (typeof node !== "object" || node === null) return undefined;
    node = node[part];
  }
  return node;
}

interface Use {
  file: string;
  path: string;
  dynamic: boolean;
}

/** The `t("...")` calls of one file, resolved against the namespace of the `useTranslations` that made the function. */
function usesIn(file: string): Use[] {
  const source = readFileSync(join(dir, file), "utf8");
  const namespaces = new Map<string, string>();
  for (const match of source.matchAll(/const (\w+) = useTranslations\("([^"]+)"\)/g)) {
    // One name, one namespace per file: the scan below could not tell two apart.
    if (namespaces.has(match[1]!) && namespaces.get(match[1]!) !== match[2]) throw new Error(`${file} uses ${match[1]} for two namespaces`);
    namespaces.set(match[1]!, match[2]!);
  }
  const uses: Use[] = [];
  for (const [name, namespace] of namespaces) {
    for (const match of source.matchAll(new RegExp(`\\b${name}(?:\\.has)?\\(\\s*(["\`])([^"\`]+)\\1`, "g"))) {
      const key = match[2]!;
      const at = key.indexOf("${");
      if (at === -1) uses.push({ file, path: `${namespace}.${key}`, dynamic: false });
      else if (at > 0) uses.push({ file, path: `${namespace}.${key.slice(0, at).replace(/\.$/, "")}`, dynamic: true });
      // A key that starts with a placeholder (`${action}Title`) is checked by the pairs below.
    }
  }
  return uses;
}

const uses = files.flatMap(usesIn);

describe("the fee screens' catalog keys", () => {
  it("scans a meaningful number of calls", () => {
    expect(files.length).toBeGreaterThan(10);
    expect(uses.length).toBeGreaterThan(150);
  });

  it.each(Object.keys(catalogs))("has every literal key in %s", (locale) => {
    const missing = uses
      .filter((use) => !use.dynamic)
      .filter((use) => typeof lookup(catalogs[locale]!, use.path) !== "string")
      .map((use) => `${use.file}: ${use.path}`);
    expect(missing).toEqual([]);
  });

  it.each(Object.keys(catalogs))("has the parent object of every dynamic key in %s", (locale) => {
    const missing = uses
      .filter((use) => use.dynamic)
      .filter((use) => {
        const node = lookup(catalogs[locale]!, use.path);
        return typeof node !== "object" || node === null || Object.keys(node).length === 0;
      })
      .map((use) => `${use.file}: ${use.path}`);
    expect(missing).toEqual([]);
  });

  // `t(`${action}Title`)` and its kin: the screens use one of these sets of actions in each namespace.
  const PAIRED = [
    { namespace: "school.fees.structures", actions: ["activate", "archive"], suffixes: ["", "Named", "Done", "Title", "Body"] },
    { namespace: "school.fees.schedules", actions: ["activate", "end"], suffixes: ["", "Done", "Title", "Body"] },
    { namespace: "school.fees.runs", actions: ["approve", "cancel"], suffixes: ["", "Done", "Title", "Body"] },
  ];

  it.each(Object.keys(catalogs))("has the action messages of each confirmation in %s", (locale) => {
    const missing = PAIRED.flatMap(({ namespace, actions, suffixes }) =>
      actions.flatMap((action) => suffixes.map((suffix) => `${namespace}.${action}${suffix}`)),
    ).filter((path) => typeof lookup(catalogs[locale]!, path) !== "string");
    expect(missing).toEqual([]);
  });

  const LISTS: { path: string; codes: readonly string[] }[] = [
    { path: "school.fees.items.categories", codes: FEE_CATEGORIES },
    { path: "school.fees.structures.cycles", codes: BILLING_CYCLES },
    { path: "school.fees.schedules.cycles", codes: BILLING_CYCLES },
    { path: "school.fees.runs.cycles", codes: BILLING_CYCLES },
    { path: "school.fees.discounts.reasons", codes: DISCOUNT_REASONS },
    { path: "school.fees.invoice.reasons", codes: CANCEL_REASONS },
    { path: "school.fees.invoiceStatus", codes: [...INVOICE_STATUSES, "DRAFT"] },
    { path: "school.fees.roles.roleNames", codes: FEE_ROLES },
    { path: "school.fees.roles.roleHints", codes: FEE_ROLES },
    { path: "school.fees.structures.status", codes: ["DRAFT", "ACTIVE", "ARCHIVED"] },
    { path: "school.fees.schedules.status", codes: ["DRAFT", "ACTIVE", "PAUSED", "ENDED"] },
    { path: "school.fees.assignments.status", codes: ["ACTIVE", "ENDED"] },
    { path: "school.fees.discounts.status", codes: ["ACTIVE", "ENDED"] },
    { path: "school.fees.discounts.types", codes: ["PERCENT", "FIXED"] },
    { path: "school.fees.runs.kind", codes: ["SCHEDULE", "MANUAL", "DRY"] },
    { path: "school.fees.runs.stage", codes: ["preview", "awaiting", "queued", "running", "done", "failed", "cancelled"] },
    { path: "school.fees.methods", codes: RECEIPT_METHODS },
    { path: "school.fees.paymentStatus", codes: MANUAL_STATUSES },
    { path: "school.fees.receiptStatus", codes: RECEIPT_STATUSES },
    { path: "school.fees.cashStatus", codes: CASH_SESSION_STATUSES },
    { path: "school.fees.cash.differenceReasons", codes: CASH_DIFFERENCE_REASONS },
    { path: "school.fees.cash.absenceReasons", codes: CASH_ABSENCE_REASONS },
    { path: "school.fees.cash.rejectionReasons", codes: CASH_REJECTION_REASONS },
    { path: "school.fees.cash.errors", codes: ["required", "amount"] },
    { path: "school.fees.payment.rejectionReasons", codes: REJECTION_REASONS },
    { path: "school.fees.payment.voidReasons", codes: VOID_REASONS },
    { path: "school.fees.credit.kinds", codes: CREDIT_KINDS },
    { path: "family.fees.credit.kinds", codes: CREDIT_KINDS },
    { path: "school.fees.returnMethods", codes: CREDIT_RETURN_METHODS },
    { path: "school.fees.creditStatus", codes: [...CREDIT_APPLICATION_STATUSES, ...CREDIT_RETURN_STATUSES] },
    { path: "school.fees.creditDetail.rejectionReasons", codes: [...CREDIT_REJECTIONS.application, ...CREDIT_REJECTIONS.return] },
    { path: "school.fees.creditDetail.voidReasons", codes: [...CREDIT_VOIDS.application, ...CREDIT_VOIDS.return] },
    { path: "school.fees.useCredit.errors", codes: ["invoice", "required", "amount"] },
    { path: "school.fees.returnCredit.errors", codes: ["required", "amount", "date", "future", "tooLong"] },
    { path: "school.fees.desk.errors", codes: ["required", "amount", "date", "future", "tooLong"] },
    ...["title", "body"].map((part) => ({
      path: "family.fees.paymentReturn",
      codes: ["succeeded", "pending", "review", "failed", "cancelled", "reversed", "unknown"].map((outcome) => `${outcome}.${part}`),
    })),
    { path: "school.fees.tabs", codes: ["payments", "cash", "receipts", "credit", "reports", "invoices", "runs", "schedules", "structures", "assignments", "discounts", "items", "plans", "roles"] },
    { path: "school.fees.reports.kinds", codes: REPORT_KINDS },
    { path: "school.fees.reports.age", codes: AGE_BUCKETS },
    { path: "school.fees.reports.cashBook.entryKinds", codes: CASH_KINDS },
    { path: "school.fees.reports.cashBook.entryStatus", codes: CASH_STATUSES },
    { path: "school.fees.reports.statement.kinds", codes: MOVEMENT_KINDS },
    {
      path: "school.fees.validation",
      codes: ["required", "amount", "percent", "number", "range", "date", "order", "sharesTotal", "tooMany", "duplicate", "pickOne"],
    },
  ];

  it.each(Object.keys(catalogs))("has a message for every code the screens list in %s", (locale) => {
    const missing = LISTS.flatMap(({ path, codes }) => codes.map((code) => `${path}.${code}`)).filter(
      (path) => typeof lookup(catalogs[locale]!, path) !== "string",
    );
    expect(missing).toEqual([]);
  });

  it("keeps the family messages free of plurals (they are shared with the phone)", () => {
    const text = JSON.stringify(lookup(catalogs.en!, "family.fees")) + JSON.stringify(lookup(catalogs.am!, "family.fees"));
    expect(text).not.toMatch(/plural|select(?:ordinal)?,/);
  });
});

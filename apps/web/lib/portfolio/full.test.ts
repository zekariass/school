import { messages } from "@school/i18n";
import { describe, expect, it } from "vitest";
import { resolveDeepLink } from "@/lib/notifications/deep-link";
import type { Rubric } from "@/lib/grading/types";
import {
  asksCollectionHistory,
  buildCollectionCreate,
  buildCollectionUpdate,
  collectionActions,
  collectionProblems,
  collectionVisibilityChoices,
  formFromCollection,
  initialCollectionForm,
  MAX_COLLECTION_ITEMS,
  moveItem,
  toggleItem,
} from "./collections";
import { buildFeedbackBody, feedbackForm, feedbackProblem, GONE_RUBRIC } from "./feedback";
import { collectionPath, workspaceCollectionPath } from "./paths";
import type { PortfolioCollection, PortfolioFeedback } from "./queries";
import { PORTFOLIO_SETTING_KEYS, portfolioSettingId } from "./settings";
import { featureScopeOfNote, isHistoryAction } from "./view";

const ID = "0f8fad5b-d9cb-469f-a165-70867728950e";
const SCHOOL_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7";

const chosen = (id: string) => ({ id, title: `Work ${id}`, status: "APPROVED" as const });

function collection(over: Partial<PortfolioCollection> = {}): PortfolioCollection {
  return {
    id: ID,
    schoolId: SCHOOL_ID,
    student: { studentId: "s1", displayName: "Amina" },
    title: "Term one",
    description: "My best work",
    collectionType: "CUSTOM",
    status: "DRAFT",
    visibility: "GUARDIANS",
    effectiveVisibility: "GUARDIANS",
    items: [
      { id: "i1", title: "A poem", status: "APPROVED" },
      { id: "i2", title: "A map", status: "DRAFT" },
    ] as PortfolioCollection["items"],
    capabilities: {},
    ...over,
  };
}

describe("collections", () => {
  it("never offers a classmates or whole-school audience, and respects the school's cap", () => {
    expect(collectionVisibilityChoices("SCHOOL")).toEqual(["STUDENT_TEACHER", "GUARDIANS"]);
    expect(collectionVisibilityChoices("STUDENT_TEACHER")).toEqual(["STUDENT_TEACHER"]);
  });

  it("checks the name and the number of pieces", () => {
    expect(collectionProblems(initialCollectionForm())).toEqual(["titleRequired"]);
    const many = Array.from({ length: MAX_COLLECTION_ITEMS + 1 }, (_, i) => chosen(String(i)));
    expect(collectionProblems({ ...initialCollectionForm(), title: "x".repeat(121), description: "y".repeat(1001), items: many })).toEqual([
      "titleTooLong",
      "descriptionTooLong",
      "tooManyItems",
    ]);
  });

  it("creates with the chosen pieces in their order", () => {
    const body = buildCollectionCreate({ ...initialCollectionForm(), title: " Term ", items: [chosen("b"), chosen("a")] });
    expect(body).toEqual({ title: "Term", description: undefined, collectionType: "CUSTOM", classId: undefined, subjectId: undefined, visibility: "GUARDIANS", itemIds: ["b", "a"] });
  });

  it("sends only what changed, and the list only when the choice or the order changed", () => {
    const saved = collection();
    const form = formFromCollection(saved);
    expect(buildCollectionUpdate(saved, form)).toEqual({});
    expect(buildCollectionUpdate(saved, { ...form, description: "" })).toEqual({ description: "" });
    expect(buildCollectionUpdate(saved, { ...form, items: moveItem(form.items, 1, -1) })).toEqual({ itemIds: ["i2", "i1"] });
  });

  it("adds and removes pieces, never past the limit", () => {
    expect(toggleItem([chosen("a")], chosen("b")).map((i) => i.id)).toEqual(["a", "b"]);
    expect(toggleItem([chosen("a")], chosen("a"))).toEqual([]);
    const full = Array.from({ length: MAX_COLLECTION_ITEMS }, (_, i) => chosen(String(i)));
    expect(toggleItem(full, chosen("extra"))).toHaveLength(MAX_COLLECTION_ITEMS);
    expect(moveItem([1, 2], 0, -1)).toEqual([1, 2]);
    expect(moveItem([1, 2], 1, 1)).toEqual([1, 2]);
  });

  it("offers exactly what the capabilities say", () => {
    expect(Object.values(collectionActions(collection())).some(Boolean)).toBe(false);
    const sentBack = collectionActions(collection({ status: "CHANGES_REQUESTED", capabilities: { canEdit: true, canSubmit: true, canDelete: true } }));
    expect(sentBack).toMatchObject({ edit: true, submit: true, resubmit: true, delete: true, review: false, reopen: false });
    expect(collectionActions(collection({ status: "APPROVED", capabilities: { canReopen: true, canArchive: true } }))).toMatchObject({ reopen: true, archive: true });
  });

  it("asks for the history only for the student or someone the API gave a control", () => {
    expect(asksCollectionHistory(collection(), "s1")).toBe(true);
    // a guardian: no capability, not the student
    expect(asksCollectionHistory(collection(), undefined)).toBe(false);
    expect(asksCollectionHistory(collection({ capabilities: { canReview: true } }), undefined)).toBe(true);
  });
});

const RUBRIC: Rubric = {
  id: "r1",
  title: "Writing",
  maxPoints: 8,
  criteria: [
    { id: "c1", title: "Ideas", weight: 1, sortOrder: 1, levels: [{ id: "l1", label: "Good", points: 4, sortOrder: 1 }] },
    { id: "c2", title: "Spelling", weight: 1, sortOrder: 2, levels: [{ id: "l2", label: "Fair", points: 2, sortOrder: 1 }] },
  ],
} as Rubric;

const saved = (over: Partial<PortfolioFeedback> = {}): PortfolioFeedback => ({
  id: "f1",
  body: "Nice",
  scores: [{ criterionId: "c1", levelId: "l1", criterionTitle: "Ideas", levelLabel: "Good", points: 4, maxPoints: 4, weight: 1, comment: "clear" }],
  rubricId: "r1",
  status: "PUBLISHED",
  createdAt: "2026-12-01T08:00:00Z",
  ...over,
});

describe("formal feedback", () => {
  it("needs a note or a rubric", () => {
    expect(feedbackProblem(feedbackForm(), undefined)).toBe("required");
    expect(feedbackProblem({ body: "Well done", rubricId: "", choices: {} }, undefined)).toBeNull();
    expect(feedbackProblem({ body: "x".repeat(2001), rubricId: "", choices: {} }, undefined)).toBe("tooLong");
  });

  it("needs one level for every criterion of the rubric", () => {
    expect(feedbackProblem(feedbackForm(saved()), RUBRIC)).toBe("rubricIncomplete");
    const complete = { body: "", rubricId: "r1", choices: { c1: { levelId: "l1", comment: " clear " }, c2: { levelId: "l2", comment: "" } } };
    expect(feedbackProblem(complete, RUBRIC)).toBeNull();
    expect(buildFeedbackBody(complete, RUBRIC)).toEqual({
      body: undefined,
      rubricId: "r1",
      scores: [
        { criterionId: "c1", levelId: "l1", comment: "clear" },
        { criterionId: "c2", levelId: "l2", comment: undefined },
      ],
    });
    expect(feedbackProblem({ ...complete, choices: { ...complete.choices, c2: { levelId: "l2", comment: "x".repeat(301) } } }, RUBRIC)).toBe("commentTooLong");
  });

  it("never drops a rubric silently when it is no longer available", () => {
    expect(feedbackProblem(feedbackForm(saved()), undefined)).toBe("rubricUnavailable");
    const orphaned = feedbackForm(saved({ rubricId: undefined }));
    expect(orphaned.rubricId).toBe(GONE_RUBRIC);
    expect(feedbackProblem(orphaned, undefined)).toBe("rubricUnavailable");
  });
});

describe("routes, settings and history", () => {
  it("opens a collection notification with the school of the notification, ids only", () => {
    expect(resolveDeepLink({ path: `/portfolio/collections/${ID}` }, { schoolId: SCHOOL_ID })).toBe(collectionPath(SCHOOL_ID, ID));
    expect(resolveDeepLink({ path: `/portfolio/collections/${ID}?next=https://evil.example#x` }, { schoolId: SCHOOL_ID })).toBe(`/portfolio/collections/${SCHOOL_ID}/${ID}`);
    expect(resolveDeepLink({ path: `/portfolio/collections/${ID}` })).toBeNull();
    expect(resolveDeepLink({ path: `/portfolio/collections/${ID}` }, { schoolId: "../x" })).toBeNull();
    // feedback is on the item's page
    expect(resolveDeepLink({ path: `/portfolio/items/${ID}` }, { schoolId: SCHOOL_ID })).toBe(`/portfolio/items/${SCHOOL_ID}/${ID}`);
    expect(workspaceCollectionPath("sunrise", ID)).toBe(`/s/sunrise/portfolio/collections/${ID}`);
  });

  it("names every portfolio setting a school may change, in both languages", () => {
    expect(PORTFOLIO_SETTING_KEYS).toContain("portfolio.full.enabled");
    expect(PORTFOLIO_SETTING_KEYS).toContain("portfolio.showcase.include_withdrawn");
    for (const key of PORTFOLIO_SETTING_KEYS) {
      const id = portfolioSettingId(key)!;
      for (const locale of ["en", "am"] as const) {
        const texts = messages[locale].school.portfolio.settings[id];
        expect(texts.title, `${locale} ${key}`).toBeTruthy();
        expect(texts.description, `${locale} ${key}`).toBeTruthy();
      }
    }
    expect(portfolioSettingId("portfolio.unknown")).toBeNull();
    expect(portfolioSettingId("toString")).toBeNull();
  });

  it("keeps the family texts free of plural forms (the phone shares them)", () => {
    for (const locale of ["en", "am"] as const) expect(JSON.stringify(messages[locale].family.portfolio)).not.toMatch(/, plural,/);
  });

  it("reads a feature's scope from its history row, and nothing else as a code", () => {
    expect(isHistoryAction("REOPENED")).toBe(true);
    expect(featureScopeOfNote("FEATURED", "SCHOOL")).toBe("SCHOOL");
    expect(featureScopeOfNote("FEATURED", "Lovely")).toBeNull();
    expect(featureScopeOfNote("APPROVED", "CLASS")).toBeNull();
  });
});

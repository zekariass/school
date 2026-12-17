import type { PortfolioDecision, PortfolioItem, PortfolioReview, PortfolioVisibility } from "./queries";

/**
 * What the item page offers. Everything comes from the API's `capabilities` of the item (the server decides, this only
 * shows or hides buttons); `featured` says which way the feature button goes.
 */
export interface ItemActions {
  edit: boolean;
  /** The submit button, labelled "send again" when the teacher asked for changes. */
  submit: boolean;
  resubmit: boolean;
  delete: boolean;
  review: boolean;
  archive: boolean;
  unarchive: boolean;
  feature: boolean;
  unfeature: boolean;
  /** Feature for the whole school's showcase (`canFeatureForSchool`, M20). */
  featureSchool: boolean;
  /** Lower a school feature to a class feature (the same people). */
  featureClass: boolean;
  /** Give formal feedback (`canGiveFeedback`, M20). */
  giveFeedback: boolean;
  comment: boolean;
  /** Share to the class story (`canShareToStory`, U-26: the API decides who, the item and the school's switch). */
  shareToStory: boolean;
  /** The Report button of the item page (`capabilities.canReport`: the API says whether this viewer may report it). */
  report: boolean;
}

export function itemActions(item: PortfolioItem): ItemActions {
  const c = item.capabilities;
  return {
    edit: !!c.canEdit,
    submit: !!c.canSubmit,
    resubmit: !!c.canSubmit && item.status === "CHANGES_REQUESTED",
    delete: !!c.canDelete,
    review: !!c.canReview,
    archive: !!c.canArchive,
    unarchive: !!c.canUnarchive,
    feature: !!c.canFeature && !item.featured,
    unfeature: !!c.canFeature && !!item.featured,
    featureSchool: !!c.canFeatureForSchool && !(item.featured && item.featuredScope === "SCHOOL"),
    featureClass: !!c.canFeatureForSchool && !!item.featured && item.featuredScope === "SCHOOL",
    giveFeedback: !!c.canGiveFeedback,
    comment: !!c.canComment,
    shareToStory: !!c.canShareToStory,
    report: !!c.canReport,
  };
}

/** True when the item shows any control at all (a card hides its action row otherwise). Reporting and sharing are on the item page only. */
export function hasAnyAction(item: PortfolioItem): boolean {
  const actions = itemActions(item);
  return Object.entries(actions).some(([name, on]) => name !== "report" && name !== "shareToStory" && on);
}

/**
 * Whether the item page shows the formal feedback section: the caller may write some, or the API counts some they may
 * read (`feedbackCount` is 0 for everybody else, and while the school does not have the full portfolio).
 */
export const showsFeedback = (item: PortfolioItem): boolean => !!item.capabilities.canGiveFeedback || (item.feedbackCount ?? 0) > 0;

export const DECISIONS: readonly PortfolioDecision[] = ["APPROVE", "REQUEST_CHANGES", "REJECT"];

export const MAX_NOTE = 500;
export const MAX_REASON = 200;

/** A decision other than approving needs a note for the student. */
export const noteRequired = (decision: PortfolioDecision): boolean => decision !== "APPROVE";

export type NoteProblem = "required" | "tooLong";

export function noteProblem(decision: PortfolioDecision, note: string): NoteProblem | null {
  const text = note.trim();
  if (noteRequired(decision) && !text) return "required";
  if (text.length > MAX_NOTE) return "tooLong";
  return null;
}

/**
 * The review request. The audience is sent only when the reviewer made it narrower while approving (the API refuses a
 * wider one); the note only when there is one.
 */
export function buildReviewBody(
  item: Pick<PortfolioItem, "visibility">,
  decision: PortfolioDecision,
  note: string,
  visibility: PortfolioVisibility,
): PortfolioReview {
  const text = note.trim();
  return {
    decision,
    note: text || undefined,
    visibility: decision === "APPROVE" && visibility !== item.visibility ? visibility : undefined,
  };
}

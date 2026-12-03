import type {
  PortfolioCollection,
  PortfolioCollectionCreate,
  PortfolioCollectionType,
  PortfolioCollectionUpdate,
  PortfolioItem,
  PortfolioStatus,
  PortfolioVisibility,
} from "./queries";
import { visibilityChoices, visibilityRank } from "./view";

/** The limits the API enforces (the API still decides). */
export const MAX_COLLECTION_TITLE = 120;
export const MAX_COLLECTION_DESCRIPTION = 1000;
export const MAX_COLLECTION_ITEMS = 50;

export const COLLECTION_TYPES: readonly PortfolioCollectionType[] = ["SUBJECT", "PROJECT", "LEARNING_GOAL", "CUSTOM"];

/** A collection reaches the student, the teachers and the family at most (the API answers 400 for CLASS and SCHOOL). */
export function collectionVisibilityChoices(maxVisibility: PortfolioVisibility | undefined): PortfolioVisibility[] {
  return visibilityChoices(maxVisibility).filter((v) => visibilityRank(v) <= visibilityRank("GUARDIANS"));
}

/** One item of the collection as the builder lists it. */
export interface ChosenItem {
  id: string;
  title: string;
  status: PortfolioStatus;
}

export const chosenFrom = (item: Pick<PortfolioItem, "id" | "title" | "status">): ChosenItem => ({
  id: item.id,
  title: item.title?.trim() ?? "",
  status: item.status,
});

/** What the student has typed and picked; it lives in the dialog's memory and survives a refused request. */
export interface CollectionFormState {
  title: string;
  description: string;
  collectionType: PortfolioCollectionType;
  /** Empty for none (the API picks the only class of a student who has exactly one). */
  classId: string;
  subjectId: string;
  visibility: PortfolioVisibility;
  /** In the order wanted. */
  items: ChosenItem[];
}

export function initialCollectionForm(): CollectionFormState {
  return { title: "", description: "", collectionType: "CUSTOM", classId: "", subjectId: "", visibility: "GUARDIANS", items: [] };
}

export function formFromCollection(collection: PortfolioCollection): CollectionFormState {
  return {
    title: collection.title ?? "",
    description: collection.description ?? "",
    collectionType: collection.collectionType,
    classId: collection.classId ?? "",
    subjectId: collection.subjectId ?? "",
    visibility: collection.visibility,
    items: (collection.items ?? []).map(chosenFrom),
  };
}

export type CollectionProblem = "titleRequired" | "titleTooLong" | "descriptionTooLong" | "tooManyItems";

export function collectionProblems(state: CollectionFormState): CollectionProblem[] {
  const problems: CollectionProblem[] = [];
  const title = state.title.trim();
  if (!title) problems.push("titleRequired");
  else if (title.length > MAX_COLLECTION_TITLE) problems.push("titleTooLong");
  if (state.description.trim().length > MAX_COLLECTION_DESCRIPTION) problems.push("descriptionTooLong");
  if (state.items.length > MAX_COLLECTION_ITEMS) problems.push("tooManyItems");
  return problems;
}

export function buildCollectionCreate(state: CollectionFormState): PortfolioCollectionCreate {
  return {
    title: state.title.trim(),
    description: state.description.trim() || undefined,
    collectionType: state.collectionType,
    classId: state.classId || undefined,
    subjectId: state.subjectId || undefined,
    visibility: state.visibility,
    itemIds: state.items.map((i) => i.id),
  };
}

/**
 * Only what changed: a field left out stays as it is. An empty description clears it. The list of items is sent only when
 * the choice or the order changed, because it replaces the collection's list.
 */
export function buildCollectionUpdate(collection: PortfolioCollection, state: CollectionFormState): PortfolioCollectionUpdate {
  const before = formFromCollection(collection);
  const body: PortfolioCollectionUpdate = {};
  if (state.title.trim() !== before.title.trim()) body.title = state.title.trim();
  if (state.description.trim() !== before.description.trim()) body.description = state.description.trim();
  if (state.collectionType !== before.collectionType) body.collectionType = state.collectionType;
  if (state.classId && state.classId !== before.classId) body.classId = state.classId;
  if (state.subjectId && state.subjectId !== before.subjectId) body.subjectId = state.subjectId;
  if (state.visibility !== before.visibility) body.visibility = state.visibility;
  const ids = state.items.map((i) => i.id);
  if (ids.join() !== before.items.map((i) => i.id).join()) body.itemIds = ids;
  return body;
}

/** Adds the item at the end, or takes it out when it is already chosen; a full list stays as it is. */
export function toggleItem(items: readonly ChosenItem[], item: ChosenItem): ChosenItem[] {
  if (items.some((i) => i.id === item.id)) return items.filter((i) => i.id !== item.id);
  return items.length >= MAX_COLLECTION_ITEMS ? [...items] : [...items, item];
}

/** Moves the entry at `index` one place up (-1) or down (+1); out of range changes nothing. */
export function moveItem<T>(items: readonly T[], index: number, by: -1 | 1): T[] {
  const target = index + by;
  const next = [...items];
  if (index < 0 || index >= items.length || target < 0 || target >= items.length) return next;
  [next[index], next[target]] = [next[target]!, next[index]!];
  return next;
}

/** What the collection page offers, straight from the API's `capabilities`. */
export interface CollectionActions {
  edit: boolean;
  submit: boolean;
  /** The submit button is labelled "send again" when the teacher asked for changes. */
  resubmit: boolean;
  reopen: boolean;
  review: boolean;
  archive: boolean;
  unarchive: boolean;
  delete: boolean;
}

export function collectionActions(collection: PortfolioCollection): CollectionActions {
  const c = collection.capabilities;
  return {
    edit: !!c.canEdit,
    submit: !!c.canSubmit,
    resubmit: !!c.canSubmit && collection.status === "CHANGES_REQUESTED",
    reopen: !!c.canReopen,
    review: !!c.canReview,
    archive: !!c.canArchive,
    unarchive: !!c.canUnarchive,
    delete: !!c.canDelete,
  };
}

export const hasCollectionAction = (collection: PortfolioCollection): boolean => Object.values(collectionActions(collection)).some(Boolean);

/**
 * The history is for the student and the reviewers (the API answers 403 to anybody else). The collection carries no flag
 * for it, so the page asks when the viewer is the student or the API gave them any control (a guardian gets none).
 */
export const asksCollectionHistory = (collection: PortfolioCollection, selfStudentId: string | undefined): boolean =>
  collection.student.studentId === selfStudentId || hasCollectionAction(collection);

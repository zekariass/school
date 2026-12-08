import type { CollectionRequest, CollectionType, CollectionUpdateRequest, PortfolioCollection, PortfolioVisibility } from './types';

/** The pure part of the collection form (M20): limits, audiences and the request bodies. The API checks all of it again. */

export const COLLECTION_LIMITS = { title: 120, description: 1000, items: 50 } as const;

export const COLLECTION_TYPES: readonly CollectionType[] = ['PROJECT', 'SUBJECT', 'LEARNING_GOAL', 'CUSTOM'];

/** A collection is never offered wider than the family (the API refuses CLASS and SCHOOL), nor above the school's cap. */
export function collectionAudiences(max: PortfolioVisibility): PortfolioVisibility[] {
  return max === 'STUDENT_TEACHER' ? ['STUDENT_TEACHER'] : ['STUDENT_TEACHER', 'GUARDIANS'];
}

export interface CollectionDraft {
  title: string;
  description: string;
  collectionType: CollectionType;
  visibility: PortfolioVisibility;
  classId: string | null;
  itemIds: string[];
}

export function draftOf(collection: PortfolioCollection | null): CollectionDraft {
  return {
    title: collection?.title ?? '',
    description: collection?.description ?? '',
    collectionType: collection?.collectionType ?? 'PROJECT',
    visibility: collection?.visibility ?? 'STUDENT_TEACHER',
    classId: collection?.classId ?? null,
    itemIds: collection?.items?.map((item) => item.id) ?? [],
  };
}

/** Ticks or unticks a piece; the order of ticking is the order in the collection. Nothing is added past the limit. */
export function toggleItem(ids: readonly string[], id: string): string[] {
  if (ids.includes(id)) return ids.filter((other) => other !== id);
  return ids.length >= COLLECTION_LIMITS.items ? [...ids] : [...ids, id];
}

export function createBody(draft: CollectionDraft): CollectionRequest {
  const description = draft.description.trim();
  return {
    title: draft.title.trim(),
    collectionType: draft.collectionType,
    visibility: draft.visibility,
    itemIds: draft.itemIds,
    ...(description ? { description } : {}),
    ...(draft.classId ? { classId: draft.classId } : {}),
  };
}

/** Only what changed (a missing field is left as it is by the API). */
export function updateBody(before: CollectionDraft, draft: CollectionDraft): CollectionUpdateRequest {
  const body: CollectionUpdateRequest = {};
  if (draft.title.trim() !== before.title.trim()) body.title = draft.title.trim();
  if (draft.description.trim() !== before.description.trim()) body.description = draft.description.trim();
  if (draft.collectionType !== before.collectionType) body.collectionType = draft.collectionType;
  if (draft.visibility !== before.visibility) body.visibility = draft.visibility;
  if (draft.classId && draft.classId !== before.classId) body.classId = draft.classId;
  if (draft.itemIds.join() !== before.itemIds.join()) body.itemIds = draft.itemIds;
  return body;
}

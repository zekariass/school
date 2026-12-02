import type { PhotoDraft } from './outbox';
import { LIMITS, acceptsPhotos, acceptsText } from './model';
import type { AssignmentFile, SubmissionType } from './types';

/**
 * The hand-in form: the words and the pictures a child is about to hand in. It lives in the screen's memory only (never storage):
 * the pictures are converted on the device (`prepareImage`) and kept until they are sent, and the unsent hand-in itself lives in
 * the memory-only outbox (`outbox.ts`), not on the phone's disk.
 */

export const MAX_FILES = LIMITS.files;

export interface HandInState {
  text: string;
  /** New pictures on the device, not uploaded yet (the outbox uploads them when there is a connection). */
  photos: PhotoDraft[];
  /** Files already on a draft started elsewhere (the web): kept unless the person removes them. */
  kept: AssignmentFile[];
}

export const emptyHandIn = (): HandInState => ({ text: '', photos: [], kept: [] });

/** The form's starting point from an open draft (made on the web): its own words and files. */
export function handInFromDraft(draft: { textContent?: string | undefined; files: readonly AssignmentFile[] }): HandInState {
  return { text: draft.textContent ?? '', photos: [], kept: [...draft.files] };
}

export type HandInAction =
  | { type: 'text'; value: string }
  | { type: 'addPhoto'; photo: PhotoDraft }
  | { type: 'removePhoto'; key: string }
  | { type: 'removeKept'; mediaId: string }
  | { type: 'reset'; state: HandInState };

export const fileCount = (state: HandInState): number => state.photos.length + state.kept.length;

export function handInReducer(state: HandInState, action: HandInAction): HandInState {
  switch (action.type) {
    case 'text':
      return { ...state, text: action.value };
    case 'addPhoto':
      if (state.photos.some((photo) => photo.key === action.photo.key) || fileCount(state) >= MAX_FILES) return state;
      return { ...state, photos: [...state.photos, action.photo] };
    case 'removePhoto':
      return state.photos.some((photo) => photo.key === action.key) ? { ...state, photos: state.photos.filter((photo) => photo.key !== action.key) } : state;
    case 'removeKept':
      return state.kept.some((file) => file.mediaId === action.mediaId) ? { ...state, kept: state.kept.filter((file) => file.mediaId !== action.mediaId) } : state;
    case 'reset':
      return action.state;
  }
}

export type HandInProblem = 'empty' | 'textTooLong' | 'tooManyFiles' | 'textNotAccepted' | 'photosNotAccepted';

/** What is wrong with a hand-in before it is sent (an empty one, words where words are not asked for); the API checks again. */
export function handInProblems(types: readonly SubmissionType[], state: HandInState): HandInProblem[] {
  const out: HandInProblem[] = [];
  const text = state.text.trim();
  if (text && !acceptsText(types)) out.push('textNotAccepted');
  if (fileCount(state) > 0 && !acceptsPhotos(types)) out.push('photosNotAccepted');
  if ([...text].length > LIMITS.text) out.push('textTooLong');
  if (fileCount(state) > MAX_FILES) out.push('tooManyFiles');
  if (!text && fileCount(state) === 0) out.push('empty');
  return out;
}

/** Whether leaving would lose something: the words or the pictures differ from how the form opened. */
export function isDirty(opened: HandInState, now: HandInState): boolean {
  if (opened === now) return false;
  const files = (state: HandInState) => [...state.kept.map((file) => file.mediaId), ...state.photos.map((photo) => photo.key)].join('|');
  return now.text.trim() !== opened.text.trim() || files(now) !== files(opened);
}

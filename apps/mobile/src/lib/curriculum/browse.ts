import { pickText } from './model';
import type { BrowseLevel, BrowseSubject, BrowseTopic, BrowseVersion } from './types';

/**
 * The browse tree of the objective picker: version (only when the school follows several), subject, grade, then the topics of
 * that subject and grade down to the objectives. Pure state and helpers; the screen asks the API for each list as the person
 * opens it and shows exactly what the API sent, in the API's order. Nothing here filters or reorders.
 */

export interface BrowseState {
  versionId: string | null;
  subjectId: string | null;
  levelId: string | null;
  /** The topics opened so far, outermost first (the API's `parentTopicId` chain). */
  trail: readonly BrowseTopic[];
}

export const BROWSE_START: BrowseState = { versionId: null, subjectId: null, levelId: null, trail: [] };

/** What the person is choosing now. `objectives` is the page of a topic (its sub-topics and its objectives are listed together). */
export type BrowseStep = 'version' | 'subject' | 'level' | 'topics';

export function browseStep(state: BrowseState): BrowseStep {
  if (!state.versionId) return 'version';
  if (!state.subjectId) return 'subject';
  if (!state.levelId) return 'level';
  return 'topics';
}

/** The versions a tag may use today: the API marks them `effectiveToday` (a retired version or one not yet in force is not offered). */
export function usableVersions<T extends Pick<BrowseVersion, 'effectiveToday'>>(versions: readonly T[]): T[] {
  return versions.filter((version) => version.effectiveToday);
}

/** With exactly one usable version the choice is made for the person. */
export function soleVersion<T extends Pick<BrowseVersion, 'effectiveToday' | 'id'>>(versions: readonly T[]): T | null {
  const usable = usableVersions(versions);
  return usable.length === 1 ? usable[0]! : null;
}

export function pickVersion(versionId: string): BrowseState {
  return { versionId, subjectId: null, levelId: null, trail: [] };
}

export function pickSubject(state: BrowseState, subjectId: string): BrowseState {
  return { ...state, subjectId, levelId: null, trail: [] };
}

export function pickLevel(state: BrowseState, levelId: string): BrowseState {
  return { ...state, levelId, trail: [] };
}

export function openTopic(state: BrowseState, topic: BrowseTopic): BrowseState {
  return { ...state, trail: [...state.trail, topic] };
}

/** The topic whose children and objectives are listed now (none at the top of a subject and grade). */
export function currentTopic(state: BrowseState): BrowseTopic | null {
  return state.trail[state.trail.length - 1] ?? null;
}

/** One step back (a trail topic, then the grade, the subject, the version). */
export function stepBack(state: BrowseState): BrowseState {
  if (state.trail.length > 0) return { ...state, trail: state.trail.slice(0, -1) };
  if (state.levelId) return { ...state, levelId: null };
  if (state.subjectId) return { ...state, subjectId: null };
  if (state.versionId) return BROWSE_START;
  return state;
}

/** Whether a "back" button makes sense: there is a step to go back to, given that a sole version cannot be left. */
export function canStepBack(state: BrowseState, versionChosenForPerson: boolean): boolean {
  if (state.trail.length > 0 || state.levelId || state.subjectId) return true;
  return state.versionId !== null && !versionChosenForPerson;
}

/** The parent id to ask the topic list for: absent at the top of a subject and grade. */
export function parentTopicId(state: BrowseState): string | undefined {
  return currentTopic(state)?.id;
}

/** Whether the opened topic has objectives of its own to list. */
export function listsObjectives(topic: Pick<BrowseTopic, 'objectiveCount'> | null): boolean {
  return topic !== null && topic.objectiveCount > 0;
}

/** A row can be opened further when it has sub-topics or objectives directly under it. */
export function isOpenable(topic: Pick<BrowseTopic, 'hasChildren' | 'objectiveCount'>): boolean {
  return topic.hasChildren || topic.objectiveCount > 0;
}

/** The words for the trail of the screen ("Mathematics, Grade 5, Fractions"): names in the viewer's language, in order. */
export function crumbs(
  state: BrowseState,
  lists: {
    versions?: readonly BrowseVersion[] | undefined;
    subjects?: readonly BrowseSubject[] | undefined;
    levels?: readonly BrowseLevel[] | undefined;
  },
  locale: string,
  options: { showVersion: boolean },
): string[] {
  const out: string[] = [];
  if (options.showVersion && state.versionId) {
    const version = lists.versions?.find((item) => item.id === state.versionId);
    if (version) out.push(version.name);
  }
  if (state.subjectId) {
    const subject = lists.subjects?.find((item) => item.id === state.subjectId);
    if (subject) out.push(pickText(subject.name, locale));
  }
  if (state.levelId) {
    const level = lists.levels?.find((item) => item.id === state.levelId);
    if (level) out.push(pickText(level.name, locale));
  }
  for (const topic of state.trail) out.push(pickText(topic.title, locale));
  return out.filter((text) => text !== '');
}

/** What a row of the list says to a screen reader beyond its title: a hint that it opens, and how many objectives sit directly in it. */
export function topicHint(topic: Pick<BrowseTopic, 'hasChildren' | 'objectiveCount'>): 'both' | 'topics' | 'objectives' | 'none' {
  if (topic.hasChildren && topic.objectiveCount > 0) return 'both';
  if (topic.hasChildren) return 'topics';
  if (topic.objectiveCount > 0) return 'objectives';
  return 'none';
}

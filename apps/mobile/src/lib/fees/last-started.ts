/**
 * Which kind of payment this phone started last, for the way back from the provider's page (`/fees/returned`): a school invoice's,
 * a tutoring lesson's or a group-class place's. The return address says nothing about the payment (and is never read), so the screen goes to the status
 * of the one the person started most recently from this app, by this kind, and never guesses between two by a clock. One word in
 * memory; dropped at sign-out with the two stores it points into (`pending.ts`, `lib/lessons/pending.ts`).
 */
export type StartedKind = 'fees' | 'lesson' | 'group';

let kind: StartedKind | null = null;

export function noteStartedKind(next: StartedKind): void {
  kind = next;
}

export const lastStartedKind = (): StartedKind | null => kind;

export function clearStartedKind(): void {
  kind = null;
}

/** Counts the ends of sessions, so that something started before a sign-out can tell that it must not touch anything now. */

let epoch = 0;

export const feesEpoch = (): number => epoch;

export function endFeesEpoch(): void {
  epoch += 1;
}

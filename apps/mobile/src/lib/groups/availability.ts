/**
 * Whether the group classes are known to be off for this person's country (the API's 403 `tutoring.group_classes_disabled`). The
 * capabilities carry no flag, so the only way to find out is to ask; once the API has said "off", no screen asks again for ten minutes
 * (the My lessons switch and the tutor's tab are probes: they must not repeat on every mount while the switch is off). Memory only; a
 * clock is passed in so the rule is tested; cleared at sign-out with the rest of the tutoring memory.
 */
export const GROUPS_OFF_MS = 10 * 60_000;

let offAt: number | null = null;

export function noteGroupsOff(now: number): void {
  offAt = now;
}

export function groupsKnownOff(now: number = Date.now()): boolean {
  return offAt !== null && now - offAt < GROUPS_OFF_MS;
}

/** Sign-out, end of the session, and any answer that shows group classes are on. */
export function clearGroupsOff(): void {
  offAt = null;
}

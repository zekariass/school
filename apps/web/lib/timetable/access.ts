/**
 * Which tabs the timetable page offers. `canManage` and `enabled` are the API's own answers (`GET .../timetable/capabilities`):
 * nothing is derived from a role here. The API checks every call again.
 */

export type TimetableTab = "my" | "class" | "teachers" | "rooms" | "changes" | "versions" | "setup";

/** The readers' tabs for everyone the API lets in, then the builder's tabs for managers; none while the timetable is off. */
export function timetableTabs(caps: { enabled: boolean; canManage: boolean } | undefined): TimetableTab[] {
  if (!caps?.enabled) return [];
  const tabs: TimetableTab[] = ["my", "class"];
  if (caps.canManage) tabs.push("teachers", "rooms", "changes", "versions", "setup");
  return tabs;
}

/** The tab to open on: a manager who teaches nothing starts at the versions, everyone else at their own lessons. */
export function defaultTab(caps: { enabled: boolean; canManage: boolean } | undefined, teaches: boolean): TimetableTab | null {
  const tabs = timetableTabs(caps);
  if (tabs.length === 0) return null;
  return caps?.canManage && !teaches ? "versions" : "my";
}

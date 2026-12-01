import type { Me } from "@/lib/server/dal";

/** A guardian: only guardian memberships (or none) and no grant anywhere. They get the family tabs; staff and administrators do not. */
export function isGuardianOnly(me: Pick<Me, "memberships" | "scopes">): boolean {
  return me.memberships.every((m) => m.type === "GUARDIAN") && me.scopes.length === 0;
}

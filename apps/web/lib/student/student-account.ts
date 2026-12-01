import type { Me } from "@/lib/server/dal";

/**
 * A student's own account: school memberships that are all STUDENT and no grant anywhere. They get the student navigation
 * (which only decides which links are shown: the API authorizes every page); anybody who is also staff or a guardian does not.
 */
export function isStudentAccount(me: Pick<Me, "memberships" | "scopes">): boolean {
  return me.memberships.length > 0 && me.memberships.every((m) => m.type === "STUDENT") && me.scopes.length === 0;
}

import { AUDIENCE_ROLES, type AccessRule, type AccessRuleRequest, type AudienceRole, type LibraryCapabilities, type RuleType } from "./types";

/** The most rules a resource holds (the API refuses more with 422 `library.too_many_rules`). */
export const MAX_RULES = 50;

/** A rule in the editor: what the API sent, or one just added (no id yet). */
export interface DraftRule {
  key: string;
  type: RuleType;
  gradeLevelId?: string;
  classId?: string;
  userId?: string;
  roles: AudienceRole[];
}

const isRole = (value: string): value is AudienceRole => (AUDIENCE_ROLES as readonly string[]).includes(value);

const isRuleType = (value: string): value is RuleType => ["PUBLIC", "SCHOOL", "GRADE_LEVEL", "CLASS", "USER"].includes(value);

/** What makes two rules the same rule: the type and its target (the roles are what is edited). */
export function ruleKey(rule: Pick<DraftRule, "type" | "gradeLevelId" | "classId" | "userId">): string {
  return [rule.type, rule.gradeLevelId ?? "", rule.classId ?? "", rule.userId ?? ""].join(":");
}

/** The rules the API sent, as editable drafts. A rule of a type this screen does not know is dropped (the API would refuse it anyway). */
export function draftsFromRules(rules: readonly AccessRule[]): DraftRule[] {
  const out: DraftRule[] = [];
  for (const rule of rules) {
    if (!isRuleType(rule.type)) continue;
    const draft: DraftRule = { key: "", type: rule.type, gradeLevelId: rule.gradeLevelId, classId: rule.classId, userId: rule.userId, roles: rule.audienceRoles.filter(isRole) };
    draft.key = ruleKey(draft);
    out.push(draft);
  }
  return out;
}

/**
 * The complete list the `PUT` replaces the rules with. Every rule is sent, including the ones of kinds this screen does not offer
 * to add (a rule for one person is kept as it is: the editor can only remove it). A rule without roles would mean "everybody",
 * so the editor never lets one be empty (`rolesProblem`).
 */
export function toRequest(rules: readonly DraftRule[]): AccessRuleRequest[] {
  return rules.map((rule) => ({
    type: rule.type,
    audienceRoles: rule.roles,
    ...(rule.gradeLevelId ? { gradeLevelId: rule.gradeLevelId } : {}),
    ...(rule.classId ? { classId: rule.classId } : {}),
    ...(rule.userId ? { userId: rule.userId } : {}),
  }));
}

/** True when a rule has no role (the API would read it as all three); the editor asks for one. */
export function rolesProblem(rules: readonly DraftRule[]): boolean {
  return rules.some((rule) => rule.roles.length === 0);
}

/** Adds a rule unless the same target is already there; a PUBLIC or SCHOOL rule is one at most. */
export function addRule(rules: readonly DraftRule[], rule: Omit<DraftRule, "key">): DraftRule[] {
  const draft: DraftRule = { ...rule, key: ruleKey(rule) };
  if (rules.some((r) => r.key === draft.key) || rules.length >= MAX_RULES) return [...rules];
  return [...rules, draft];
}

export function removeRule(rules: readonly DraftRule[], key: string): DraftRule[] {
  return rules.filter((r) => r.key !== key);
}

export function toggleRole(rules: readonly DraftRule[], key: string, role: AudienceRole): DraftRule[] {
  return rules.map((rule) => {
    if (rule.key !== key) return rule;
    const roles = rule.roles.includes(role) ? rule.roles.filter((r) => r !== role) : [...rule.roles, role];
    return { ...rule, roles: AUDIENCE_ROLES.filter((r) => roles.includes(r)) };
  });
}

/**
 * The kinds of rule the editor offers to add, from what the API says the person may do: a school-wide rule needs the manager
 * permission and a public one the right to share publicly (`capabilities.canManage`, `canSharePublicly`). The API answers 403
 * `library.audience_denied` again for anything it does not allow.
 */
export function offeredRuleTypes(capabilities: Pick<LibraryCapabilities, "canManage" | "canSharePublicly"> | undefined): RuleType[] {
  const types: RuleType[] = ["CLASS", "GRADE_LEVEL"];
  if (capabilities?.canManage) types.unshift("SCHOOL");
  if (capabilities?.canSharePublicly) types.push("PUBLIC");
  return types;
}

/** True when the list shares with the public (only an open licence may; the API says 422 `library.public_needs_open_license`). */
export function sharesPublicly(rules: readonly DraftRule[]): boolean {
  return rules.some((rule) => rule.type === "PUBLIC");
}

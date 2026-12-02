import { describe, expect, it } from "vitest";
import { addRule, draftsFromRules, offeredRuleTypes, removeRule, rolesProblem, ruleKey, toggleRole, toRequest } from "./access";
import type { AccessRule } from "./types";

const rules: AccessRule[] = [
  { id: "1", type: "GRADE_LEVEL", gradeLevelId: "g1", audienceRoles: ["STUDENT", "TEACHER"] },
  { id: "2", type: "USER", userId: "u1", audienceRoles: ["TEACHER"] },
  { id: "3", type: "SOMETHING_NEW", audienceRoles: ["STUDENT"] },
];

describe("the access rules editor", () => {
  it("keeps what the API sent, including a rule for one person, and drops a kind it does not know", () => {
    const drafts = draftsFromRules(rules);
    expect(drafts.map((d) => d.type)).toEqual(["GRADE_LEVEL", "USER"]);
    expect(toRequest(drafts)).toEqual([
      { type: "GRADE_LEVEL", audienceRoles: ["STUDENT", "TEACHER"], gradeLevelId: "g1" },
      { type: "USER", audienceRoles: ["TEACHER"], userId: "u1" },
    ]);
  });

  it("adds a rule for a class once, with all three roles", () => {
    const once = addRule([], { type: "CLASS", classId: "c1", roles: ["STUDENT", "TEACHER", "GUARDIAN"] });
    expect(once).toHaveLength(1);
    expect(addRule(once, { type: "CLASS", classId: "c1", roles: ["STUDENT"] })).toHaveLength(1);
    expect(addRule(once, { type: "CLASS", classId: "c2", roles: ["STUDENT"] })).toHaveLength(2);
    expect(ruleKey({ type: "CLASS", classId: "c1" })).toBe("CLASS::c1:");
  });

  it("removes a rule and toggles a role, keeping the roles in their fixed order", () => {
    const drafts = draftsFromRules(rules);
    expect(removeRule(drafts, drafts[0]!.key)).toHaveLength(1);
    const toggled = toggleRole(drafts, drafts[0]!.key, "GUARDIAN");
    expect(toggled[0]!.roles).toEqual(["STUDENT", "TEACHER", "GUARDIAN"]);
    expect(toggleRole(toggled, drafts[0]!.key, "STUDENT")[0]!.roles).toEqual(["TEACHER", "GUARDIAN"]);
  });

  it("refuses a rule without a role (the API would read it as everybody)", () => {
    const drafts = draftsFromRules([{ id: "1", type: "SCHOOL", audienceRoles: ["STUDENT"] }]);
    expect(rolesProblem(drafts)).toBe(false);
    expect(rolesProblem(toggleRole(drafts, drafts[0]!.key, "STUDENT"))).toBe(true);
  });

  it("offers school-wide and public rules only from the API's capabilities", () => {
    expect(offeredRuleTypes({ canManage: false, canSharePublicly: false })).toEqual(["CLASS", "GRADE_LEVEL"]);
    expect(offeredRuleTypes({ canManage: true, canSharePublicly: false })).toEqual(["SCHOOL", "CLASS", "GRADE_LEVEL"]);
    expect(offeredRuleTypes({ canManage: true, canSharePublicly: true })).toEqual(["SCHOOL", "CLASS", "GRADE_LEVEL", "PUBLIC"]);
    expect(offeredRuleTypes(undefined)).toEqual(["CLASS", "GRADE_LEVEL"]);
  });
});

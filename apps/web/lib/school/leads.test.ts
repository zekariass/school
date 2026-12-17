import { describe, expect, it } from "vitest";
import { leadNotice, type LeadCapability } from "./leads";

const base: LeadCapability = {
  hasLead: true,
  leadCount: 2,
  leadRequiredForStudentFeatures: true,
  studentMessagingEnabled: false,
  studentContributionsEnabled: false,
  studentFeaturesOnWithoutLead: false,
  guardedSettings: [],
};

describe("leadNotice", () => {
  it("says nothing when the school has leads to spare", () => {
    expect(leadNotice(base)).toBe("ok");
    expect(leadNotice({ ...base, studentMessagingEnabled: true })).toBe("ok");
  });

  it("warns when there is no lead, and louder when student features are on without one", () => {
    expect(leadNotice({ ...base, hasLead: false, leadCount: 0 })).toBe("noLead");
    expect(leadNotice({ ...base, hasLead: false, leadCount: 0, studentMessagingEnabled: true, studentFeaturesOnWithoutLead: true })).toBe(
      "featuresWithoutLead",
    );
  });

  it("explains that the only lead stays while student features are on (the API refuses the removal)", () => {
    expect(leadNotice({ ...base, leadCount: 1, studentContributionsEnabled: true })).toBe("lastLead");
    expect(leadNotice({ ...base, leadCount: 1 })).toBe("ok");
    expect(leadNotice({ ...base, leadCount: 1, studentMessagingEnabled: true, leadRequiredForStudentFeatures: false })).toBe("ok");
  });
});

import { messages } from "@school/i18n";
import { createTranslator } from "next-intl";
import { describe, expect, it } from "vitest";

/** Browser walk of the marketplace: "1 learners have paid" and "Up to 1 learners" (the mobile catalog stays plural-free). */
describe("group class texts with a count of learners", () => {
  const t = createTranslator({ locale: "en", messages: messages.en, namespace: "groupClasses" });
  it.each([
    ["tutor.section.placesLine", { taken: 1, max: 6, paid: 1, min: 1 }, "At least 1 paid learner is needed."],
    ["tutor.section.placesLine", { taken: 1, max: 6, paid: 1, min: 2 }, "At least 2 paid learners are needed."],
    ["tutor.section.minNote", { min: 1 }, "If fewer than 1 learner has paid"],
    ["tutor.section.minNote", { min: 3 }, "If fewer than 3 learners have paid"],
    ["detail.upTo", { count: 1 }, "Up to 1 learner in a class"],
    ["detail.upTo", { count: 6 }, "Up to 6 learners in a class"],
  ] as const)("%s %j says %s", (key, values, expected) => {
    expect((t as unknown as (k: string, v: object) => string)(key, values)).toContain(expected);
  });
});

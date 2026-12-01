import { isValidElement, type ReactElement } from "react";
import { describe, expect, it, vi } from "vitest";
import { AppHeader } from "./app-header";

vi.mock("next-intl/server", () => ({ getTranslations: async () => (key: string) => ({ guardian: "Parent", student: "Student" })[key] ?? key }));
vi.mock("@/components/site-header", () => ({ SiteHeader: () => null }));
vi.mock("@/components/family/family-nav", () => ({ FamilyNav: () => null }));
vi.mock("@/components/student/student-nav", () => ({ StudentNav: () => null }));

type HeaderProps = { user: { name: string; detail?: string }; nav?: unknown };
type TestMe = Parameters<typeof AppHeader>[0]["me"];
const propsOf = async (me: TestMe) => {
  const element = (await AppHeader({ me })) as ReactElement<HeaderProps>;
  expect(isValidElement(element)).toBe(true);
  return element.props;
};

describe("AppHeader", () => {
  it("gives a guardian the family navigation and the Parent label", async () => {
    const props = await propsOf({ displayName: "Selam", memberships: [{ type: "GUARDIAN" } as never], scopes: [] });
    expect(props.user).toEqual({ name: "Selam", detail: "Parent" });
    expect(props.nav).toBeTruthy();
  });

  it("gives staff the plain bar: no family pills, no label invented for them", async () => {
    const props = await propsOf({ displayName: "Bekele", memberships: [{ type: "TEACHER" } as never], scopes: [] });
    expect(props.user).toEqual({ name: "Bekele" });
    expect(props.nav).toBeUndefined();
  });

  it("gives a student the student navigation and the Student label", async () => {
    const props = await propsOf({ displayName: "Hana", memberships: [{ type: "STUDENT" } as never], scopes: [] });
    expect(props.user).toEqual({ name: "Hana", detail: "Student" });
    expect(props.nav).toBeTruthy();
  });

  it("gives somebody who is a student and staff the plain bar", async () => {
    const props = await propsOf({ displayName: "Abel", memberships: [{ type: "STUDENT" } as never, { type: "TEACHER" } as never], scopes: [] });
    expect(props.user).toEqual({ name: "Abel" });
    expect(props.nav).toBeUndefined();
  });
});

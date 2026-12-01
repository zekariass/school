import { isValidElement, type ReactElement } from "react";
import { describe, expect, it, vi } from "vitest";
import { AppHeader } from "./app-header";

vi.mock("next-intl/server", () => ({ getTranslations: async () => (key: string) => (key === "guardian" ? "Parent" : key) }));
vi.mock("@/components/site-header", () => ({ SiteHeader: () => null }));
vi.mock("@/components/family/family-nav", () => ({ FamilyNav: () => null }));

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
});

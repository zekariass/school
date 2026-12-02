import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { Tabs, TabsList } from "@/components/ui/tabs";
import { ClassTabTrigger, type ClassTabId } from "./class-tabs";

const ALL: ClassTabId[] = ["points", "toolkit", "attendance", "absences", "feed", "portfolio", "assignments", "grades", "roster", "teachers", "groups", "codes", "consent", "settings"];

function render() {
  return renderToStaticMarkup(
    <Tabs value="points">
      <TabsList variant="line">
        {ALL.map((id) => (
          <ClassTabTrigger key={id} id={id} label={id.toUpperCase()} testId={`tab-${id}`} />
        ))}
      </TabsList>
    </Tabs>,
  );
}

describe("the class tabs", () => {
  const html = render();

  it("renders every tab as a real tab with a label, an icon and its test id", () => {
    expect(html.match(/role="tab"/g)).toHaveLength(ALL.length);
    for (const id of ALL) {
      expect(html).toContain(`data-testid="tab-${id}"`);
      expect(html).toContain(id.toUpperCase());
    }
    expect(html.match(/<svg/g)).toHaveLength(ALL.length);
  });

  it("marks only the active tab as selected, and gives every tab a 44 px target", () => {
    expect(html.match(/aria-selected="true"/g)).toHaveLength(1);
    expect(html).toContain("min-h-11");
  });

  it("keeps the icons out of the reading order", () => {
    expect(html.match(/aria-hidden="true"/g)!.length).toBeGreaterThanOrEqual(ALL.length);
  });
});

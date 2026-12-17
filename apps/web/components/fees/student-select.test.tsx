import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { SchoolProvider } from "@/components/school/school-context";
import { fk } from "@/lib/fees/queries";
import { sk } from "@/lib/school/queries";
import { StudentSelect } from "./student-select";

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "UTC", country: { currencyCode: "USD" } as never };

function render(ui: React.ReactNode, seed: (client: QueryClient) => void) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  return renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <SchoolProvider school={SCHOOL} userId="u1" permissions={["school.fees.read"]} isTeacher={false} isStaff>
          {ui}
        </SchoolProvider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

describe("StudentSelect for the fee desk", () => {
  it("lists what the fee picker answered, with the class and campus to tell two students of one name apart", () => {
    const html = render(<StudentSelect label="Student" value={null} onChange={() => undefined} from="fees" />, (client) =>
      client.setQueryData(fk.students(SCHOOL.id, { picker: true, anyStatus: false, q: "" }), [
        { id: "a", name: "Abel Kebede", detail: "5A · North" },
        { id: "b", name: "Abel Kebede", detail: "5B" },
      ]),
    );
    expect(html.match(/Abel Kebede/g)).toHaveLength(2);
    expect(html).toContain("5A · North");
    expect(html).toContain("5B");
    expect(html).not.toContain("Could not search");
  });

  it("does not read the school's student list for the fee desk", () => {
    // Seeding only the school list's key leaves the fee picker pending: it never looks there.
    const html = render(<StudentSelect label="Student" value={null} onChange={() => undefined} from="fees" />, (client) =>
      client.setQueryData(sk.studentList(SCHOOL.id, { picker: true, anyStatus: false, q: "" }), [{ id: "x", name: "Hidden Name" }]),
    );
    expect(html).not.toContain("Hidden Name");
    expect(html).toContain("Searching");
  });

  it("shows the chosen student as a chip", () => {
    const html = render(<StudentSelect label="Student" value={{ id: "a", name: "Abel Kebede" }} onChange={() => undefined} from="fees" />, () => undefined);
    expect(html).toContain("Abel Kebede");
    expect(html).toContain("Choose a different student than Abel Kebede");
  });
});

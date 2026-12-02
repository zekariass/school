import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { messages } from "@school/i18n";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { DataSaverContext } from "@/components/data-saver";
import { SchoolProvider } from "@/components/school/school-context";
import { ApiRequestError } from "@/lib/api-error";
import { AUDIO_MEDIA, capabilities, category, collection, IMAGE_MEDIA, PDF_MEDIA, resource } from "@/lib/library/fixtures";
import { EMPTY_FILTERS, toQuery } from "@/lib/library/filters";
import { lk } from "@/lib/library/queries";
import type { LibraryCapabilities, LibraryCollectionDetail, LibraryResource } from "@/lib/library/types";
import { CollectionDetail } from "./collection-detail";
import { CollectionsView } from "./collections-view";
import { LibraryView } from "./library-view";
import { ResourceDetail } from "./resource-detail";
import { StatusBadge } from "./badges";

vi.mock("@/components/calendar-preference", () => ({
  useFormatInstant: () => (instant: string | Date) => `at ${String(instant)}`,
  useFormatDate: () => (date: string | null | undefined) => date ?? "",
  useCalendarPreference: () => ({ calendar: "gregorian", calendars: ["gregorian"], setCalendar: () => undefined }),
}));
vi.mock("@/components/media/media-image", () => ({
  MediaImage: ({ alt, variant }: { alt: string; variant: string }) => (
    <span data-picture data-variant={variant}>
      {alt}
    </span>
  ),
}));
vi.mock("@/i18n/navigation", () => ({
  Link: ({ href, children, ...rest }: { href: string; children: React.ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
  usePathname: () => "/s/sunrise/library",
  useRouter: () => ({ push: () => undefined }),
}));

const SCHOOL = { id: "sch-1", slug: "sunrise", name: "Sunrise", timezone: "Africa/Nairobi", country: { languageCodes: ["en", "am"] } as never };
const T = messages.en.school.library;

function render(ui: React.ReactNode, seed: (client: QueryClient) => void = () => undefined, saver = false) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } });
  seed(client);
  const html = renderToStaticMarkup(
    <NextIntlClientProvider locale="en" messages={messages.en}>
      <QueryClientProvider client={client}>
        <DataSaverContext.Provider value={{ saver, ready: true, choice: null, browserAsks: false, setChoice: () => undefined }}>
          <SchoolProvider school={SCHOOL} userId="u1" permissions={[]} isTeacher isStaff={false}>
            {ui}
          </SchoolProvider>
        </DataSaverContext.Provider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
  // React escapes an apostrophe; the sentences of the catalog are compared as written.
  return html.replace(/&#x27;/g, "'");
}

const pages = <T,>(items: T[]) => ({ pages: [{ items, nextCursor: null }], pageParams: [undefined] });

const seedCaps = (caps: LibraryCapabilities) => (client: QueryClient) => client.setQueryData(lk.capabilities(SCHOOL.id), caps);

function seedBrowse(caps: LibraryCapabilities, items: LibraryResource[]) {
  return (client: QueryClient) => {
    seedCaps(caps)(client);
    client.setQueryData(lk.list(SCHOOL.id, toQuery(EMPTY_FILTERS)), pages(items));
    client.setQueryData(lk.grades(SCHOOL.id), [{ id: "g1", name: "Grade 4", active: true, sequence: 4 }]);
    client.setQueryData(lk.subjects(SCHOOL.id), [{ id: "s1", name: "Maths", active: true }]);
    client.setQueryData(lk.categories(SCHOOL.id), [category("cat1", "Worksheets")]);
  };
}

describe("the library page", () => {
  const items = [
    resource({ id: "r1", title: "Fractions revision", gradeLevelId: "g1", subjectId: "s1", media: PDF_MEDIA as never }),
    resource({ id: "r2", title: "Picture of a leaf", status: "DRAFT", mine: true, media: IMAGE_MEDIA as never, licenseType: "CC_BY" }),
    resource({ id: "r3", title: "Khan video", resourceType: "VIDEO", externalUrl: "https://videos.example.org/watch?v=1" }),
  ];

  it("lists what the API sent with links by id, the grade and subject, the licence and the status words", () => {
    const html = render(<LibraryView />, seedBrowse(capabilities(), items));
    expect(html.match(/data-testid="library-card"/g)).toHaveLength(3);
    expect(html).toContain('href="/s/sunrise/library/resources/r1"');
    expect(html).toContain("Fractions revision");
    expect(html).toContain("Grade 4");
    expect(html).toContain("Maths");
    expect(html).toContain("Creative Commons BY");
    // a draft says so in words; a published resource says nothing extra
    expect(html).toContain(T.status.DRAFT);
    expect(html).toContain("Added by you");
    // a link shows only the host
    expect(html).toContain("videos.example.org");
    expect(html).not.toContain("watch?v=1");
    // a picture uses the small rendition; a PDF only an icon (no preview in a list)
    expect(html).toContain('data-variant="THUMB"');
    expect(html).not.toContain("PDF_PREVIEW");
  });

  it("offers a contributor the new-resource button and the status and 'mine' filters, and no category manager", () => {
    const html = render(<LibraryView />, seedBrowse(capabilities({ canContribute: true }), items));
    expect(html).toContain('data-testid="library-new"');
    expect(html).toContain(T.filters.mine);
    expect(html).toContain(T.filters.status);
    expect(html).not.toContain('data-testid="library-manage-categories"');
  });

  it("gives a plain reader the search and filters only", () => {
    const html = render(<LibraryView />, seedBrowse(capabilities({ canContribute: false, canManage: false }), items));
    expect(html).not.toContain('data-testid="library-new"');
    expect(html).not.toContain(T.filters.mine);
    expect(html).not.toContain(`>${T.filters.status}<`);
    expect(html).toContain('data-testid="library-search"');
    expect(html).toContain(T.filters.grade);
    expect(html).toContain(T.filters.subject);
    expect(html).toContain(T.filters.category);
    expect(html).toContain(T.filters.language);
    expect(html).toContain(T.objectives.filter);
  });

  it("gives a manager the category manager and the status filter", () => {
    const html = render(<LibraryView />, seedBrowse(capabilities({ canManage: true, canContribute: false }), items));
    expect(html).toContain('data-testid="library-manage-categories"');
    expect(html).toContain(T.filters.status);
  });

  it("says what to do on an empty library, and for a contributor offers to add the first resource", () => {
    expect(render(<LibraryView />, seedBrowse(capabilities({ canContribute: false }), []))).toContain(T.empty);
    expect(render(<LibraryView />, seedBrowse(capabilities({ canContribute: true }), []))).toContain(T.emptyContributor);
  });

  it("says the library is off, and offers nothing else, when the API answers library.feature_disabled", () => {
    const html = render(<LibraryView />, (client) => {
      client.getQueryCache().build(client, { queryKey: lk.capabilities(SCHOOL.id) }).setState({
        status: "error",
        error: new ApiRequestError(403, { code: "library.feature_disabled" } as never),
        data: undefined,
        dataUpdateCount: 0,
        dataUpdatedAt: 0,
        errorUpdateCount: 1,
        errorUpdatedAt: Date.now(),
        fetchFailureCount: 1,
        fetchFailureReason: null,
        fetchMeta: null,
        isInvalidated: false,
        fetchStatus: "idle",
      });
    });
    expect(html).toContain(T.featureOff);
    expect(html).not.toContain('data-testid="library-browse"');
  });
});

describe("a resource page", () => {
  const page = (r: LibraryResource, caps = capabilities()) => (client: QueryClient) => {
    seedCaps(caps)(client);
    client.setQueryData(lk.one(SCHOOL.id, r.id), r);
    client.setQueryData(lk.objectives(SCHOOL.id, r.id), []);
  };
  const ids = (html: string) => [...html.matchAll(/data-testid="(library-(?:edit|publish-button|access-button|unpublish|archive|reinstate|takedown|add-to-collection|delete|report|download))"/g)].map((m) => m[1]);

  it("gives a reader of a published resource only the report button (and a collection for staff)", () => {
    const r = resource({ capabilities: { canReport: true } });
    expect(ids(render(<ResourceDetail resourceId="r1" />, page(r, capabilities({ canContribute: false }))))).toEqual(["library-report"]);
    expect(ids(render(<ResourceDetail resourceId="r1" />, page(r)))).toEqual(["library-add-to-collection", "library-report"]);
  });

  it("gives the author of a draft the edit, publish, access and delete buttons from the capabilities", () => {
    const r = resource({ status: "DRAFT", mine: true, capabilities: { canEdit: true, canPublish: true, canDelete: true } });
    expect(ids(render(<ResourceDetail resourceId="r1" />, page(r)))).toEqual(["library-edit", "library-publish-button", "library-access-button", "library-archive", "library-delete"]);
  });

  it("gives the manager of a published resource take down, and of a taken-down one reinstate with the reason", () => {
    const published = resource({ capabilities: { canEdit: true, canDelete: true, canTakeDown: true } });
    expect(ids(render(<ResourceDetail resourceId="r1" />, page(published, capabilities({ canManage: true, canContribute: true }))))).toContain("library-takedown");
    const down = resource({ status: "TAKEN_DOWN", takedownReason: "Copyright complaint", capabilities: { canEdit: true, canDelete: true } });
    const html = render(<ResourceDetail resourceId="r1" />, page(down, capabilities({ canManage: true })));
    expect(ids(html)).toContain("library-reinstate");
    expect(ids(html)).not.toContain("library-takedown");
    expect(html).toContain("Copyright complaint");
    expect(html).toContain(T.status.TAKEN_DOWN);
  });

  it("opens a link resource in a new tab without opener or referrer, and says it is another website", () => {
    const html = render(<ResourceDetail resourceId="r1" />, page(resource({ resourceType: "LINK", externalUrl: "https://example.org/lesson" })));
    expect(html).toContain('href="https://example.org/lesson"');
    expect(html).toContain('rel="noopener noreferrer"');
    expect(html).toContain('target="_blank"');
    expect(html).toContain("example.org");
  });

  it("never renders an unsafe link", () => {
    const html = render(<ResourceDetail resourceId="r1" />, page(resource({ resourceType: "LINK", externalUrl: "javascript:alert(1)" })));
    expect(html).not.toContain("javascript:");
    expect(html).toContain(T.viewer.linkInvalid);
  });

  it("shows a picture in the viewer's rendition and no download for it", () => {
    const html = render(<ResourceDetail resourceId="r1" />, page(resource({ media: IMAGE_MEDIA as never, capabilities: { canDownload: true } })));
    expect(html).toContain('data-variant="MEDIUM"');
    expect(html).not.toContain('data-testid="library-download"');
  });

  it("shows the first page of a PDF, and a download only where the API allows it", () => {
    const view = render(<ResourceDetail resourceId="r1" />, page(resource({ media: PDF_MEDIA as never })));
    expect(view).toContain('data-variant="PDF_PREVIEW"');
    expect(view).toContain(T.viewer.firstPageOnly);
    expect(view).not.toContain('data-testid="library-download"');
    const open = render(<ResourceDetail resourceId="r1" />, page(resource({ media: PDF_MEDIA as never, downloadable: true, capabilities: { canDownload: true } })));
    expect(open).toContain('data-testid="library-download"');
  });

  it("does not load the PDF preview under the data saver until it is asked for", () => {
    const html = render(<ResourceDetail resourceId="r1" />, page(resource({ media: PDF_MEDIA as never })), true);
    expect(html).not.toContain("PDF_PREVIEW");
    expect(html).toContain('data-testid="library-pdf-show"');
  });

  it("plays audio only after a press, and says so when the recording cannot be played here", () => {
    const playable = render(<ResourceDetail resourceId="r1" />, page(resource({ resourceType: "AUDIO", media: AUDIO_MEDIA as never, downloadable: true, capabilities: { canDownload: true } })));
    expect(playable).toContain('data-testid="library-audio-play"');
    expect(playable).not.toContain("<audio");
    const blocked = render(<ResourceDetail resourceId="r1" />, page(resource({ resourceType: "AUDIO", media: AUDIO_MEDIA as never })));
    expect(blocked).toContain(T.viewer.audioNotShared);
  });

  it("shows the licence, the rights note and the facts, and plain-text description", () => {
    const html = render(
      <ResourceDetail resourceId="r1" />,
      (client) => {
        page(resource({ gradeLevelId: "g1", subjectId: "s1", authorName: "A. Teacher", description: "<b>bold</b>" }))(client);
        client.setQueryData(lk.grades(SCHOOL.id), [{ id: "g1", name: "Grade 4", active: true, sequence: 4 }]);
        client.setQueryData(lk.subjects(SCHOOL.id), [{ id: "s1", name: "Maths", active: true }]);
      },
    );
    expect(html).toContain(T.licenses.OWNED);
    expect(html).toContain(T.resource.rightsConfirmed);
    expect(html).toContain("Grade 4");
    expect(html).toContain("A. Teacher");
    expect(html).toContain("&lt;b&gt;bold&lt;/b&gt;");
  });

  it("says a resource is held back while a report is looked at", () => {
    expect(render(<ResourceDetail resourceId="r1" />, page(resource({ heldByModeration: true })))).toContain('data-testid="library-held"');
  });

  it("says nothing exists for a 404 and does not say why", () => {
    const html = render(<ResourceDetail resourceId="r9" />, (client) => {
      seedCaps(capabilities())(client);
      client.getQueryCache().build(client, { queryKey: lk.one(SCHOOL.id, "r9") }).setState({
        status: "error",
        error: new ApiRequestError(404),
        data: undefined,
        dataUpdateCount: 0,
        dataUpdatedAt: 0,
        errorUpdateCount: 1,
        errorUpdatedAt: Date.now(),
        fetchFailureCount: 1,
        fetchFailureReason: null,
        fetchMeta: null,
        isInvalidated: false,
        fetchStatus: "idle",
      });
    });
    expect(html).toContain('data-testid="nothing-here"');
  });
});

describe("status badges", () => {
  it("say the status in words", () => {
    const html = render(
      <>
        <StatusBadge status="DRAFT" />
        <StatusBadge status="TAKEN_DOWN" />
        <StatusBadge status="ARCHIVED" />
      </>,
    );
    expect(html).toContain(T.status.DRAFT);
    expect(html).toContain(T.status.TAKEN_DOWN);
    expect(html).toContain(T.status.ARCHIVED);
  });
});

describe("collections", () => {
  it("lists the collections with their counts and visibility, linking by id", () => {
    const html = render(<CollectionsView canCreate />, (client) =>
      client.setQueryData(lk.collections(SCHOOL.id), pages([collection(), collection({ id: "c2", title: "School set", mine: false, visibility: "SCHOOL", resourceCount: 5 })])),
    );
    expect(html.match(/data-testid="library-collection-card"/g)).toHaveLength(2);
    expect(html).toContain('href="/s/sunrise/library/collections/c2"');
    expect(html).toContain("Resources: 5");
    expect(html).toContain("Only me");
    expect(html).toContain('data-testid="library-collection-new"');
  });

  it("does not offer to start a collection to somebody who cannot", () => {
    expect(render(<CollectionsView canCreate={false} />, (client) => client.setQueryData(lk.collections(SCHOOL.id), pages([])))).not.toContain('data-testid="library-collection-new"');
  });

  const detail = (mine: boolean, visibility: "PRIVATE" | "SCHOOL" = "PRIVATE", caps = capabilities()) => (client: QueryClient) => {
    seedCaps(caps)(client);
    const data: LibraryCollectionDetail = { collection: collection({ mine, visibility }), resources: [resource({ id: "r1", title: "First" }), resource({ id: "r2", title: "Second" })] };
    client.setQueryData(lk.collection(SCHOOL.id, "c1"), data);
  };

  it("lets the owner reorder, remove, add and edit", () => {
    const html = render(<CollectionDetail collectionId="c1" />, detail(true));
    expect(html).toContain('data-testid="library-collection-add"');
    expect(html).toContain('data-testid="library-collection-edit"');
    expect(html).toContain("Move item 1 down");
    expect(html).toContain("Remove item 2");
    // the first item cannot move up
    expect(html).toMatch(/aria-label="Move item 1 up"[^>]*disabled/);
    expect(html.indexOf("First")).toBeLessThan(html.indexOf("Second"));
  });

  it("gives another reader the list and nothing to change", () => {
    const html = render(<CollectionDetail collectionId="c1" />, detail(false, "SCHOOL"));
    expect(html).not.toContain('data-testid="library-collection-add"');
    expect(html).not.toContain("Move item");
    expect(html).not.toContain('data-testid="library-collection-delete"');
    expect(render(<CollectionDetail collectionId="c1" />, detail(false, "SCHOOL", capabilities({ canManage: true })))).toContain('data-testid="library-collection-delete"');
  });
});

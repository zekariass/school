import { describe, expect, it } from "vitest";
import { canOpenLibrary, navItems, schoolAccess, type MeLike } from "@/lib/school/access";
import { ApiRequestError } from "@/lib/api-error";
import { AUDIO_MEDIA, category, collection, IMAGE_MEDIA, PDF_MEDIA, resource } from "./fixtures";
import { categoryOptions, collectionActions, fileKind, hostOf, isFeatureOff, isNothingHere, knownOr, localizedName, moveItem, resourceActions, safeExternalHref } from "./view";

describe("how a resource is opened", () => {
  it("tells pictures, PDFs, audio and links apart by what the API sent", () => {
    expect(fileKind(resource({ media: IMAGE_MEDIA as never }))).toBe("IMAGE");
    expect(fileKind(resource({ media: PDF_MEDIA as never }))).toBe("PDF");
    expect(fileKind(resource({ media: AUDIO_MEDIA as never }))).toBe("AUDIO");
    expect(fileKind(resource({ externalUrl: "https://example.org/a" }))).toBe("LINK");
    expect(fileKind(resource({ media: { ...PDF_MEDIA, mimeType: "application/zip" } as never }))).toBe("FILE");
    expect(fileKind(resource())).toBe("FILE");
  });

  it("opens only plain http and https links, without credentials", () => {
    expect(safeExternalHref("https://example.org/path?x=1")).toBe("https://example.org/path?x=1");
    expect(safeExternalHref("http://example.org")).toBe("http://example.org/");
    for (const bad of ["javascript:alert(1)", "data:text/html,hi", "file:///etc/passwd", "ftp://example.org", "https://user:pw@example.org", "//example.org", "example.org", "", null, undefined]) {
      expect(safeExternalHref(bad)).toBeNull();
    }
  });

  it("shows only the host of a link on a card", () => {
    expect(hostOf("https://docs.example.org/very/long/path?token=abc")).toBe("docs.example.org");
    expect(hostOf("javascript:alert(1)")).toBeNull();
  });
});

describe("the buttons of a resource (from its own capabilities)", () => {
  const manager = { canManage: true };
  const staff = { canManage: false };

  it("offers nothing to a reader who can only report", () => {
    const actions = resourceActions(resource({ capabilities: { canReport: true } }), staff);
    expect(actions).toEqual({ edit: false, publish: false, unpublish: false, archive: false, delete: false, takeDown: false, reinstate: false, download: false, report: true, access: false, objectives: false });
  });

  it("offers an author the edit, the access rules and the moves their status allows", () => {
    const draft = resourceActions(resource({ status: "DRAFT", capabilities: { canEdit: true, canPublish: true, canDelete: true } }), staff);
    expect(draft).toMatchObject({ edit: true, publish: true, delete: true, access: true, objectives: true, unpublish: false, archive: true });
    const published = resourceActions(resource({ status: "PUBLISHED", capabilities: { canEdit: true, canDelete: true } }), staff);
    expect(published).toMatchObject({ publish: false, unpublish: true, archive: true });
    const archived = resourceActions(resource({ status: "ARCHIVED", capabilities: { canEdit: true, canPublish: true } }), staff);
    expect(archived).toMatchObject({ publish: true, unpublish: false, archive: false });
  });

  it("offers take down and reinstate to the library manager only", () => {
    expect(resourceActions(resource({ capabilities: { canTakeDown: true } }), manager).takeDown).toBe(true);
    expect(resourceActions(resource({ status: "TAKEN_DOWN" }), manager).reinstate).toBe(true);
    expect(resourceActions(resource({ status: "TAKEN_DOWN" }), staff).reinstate).toBe(false);
    expect(resourceActions(resource({ status: "PUBLISHED" }), manager).reinstate).toBe(false);
  });

  it("offers a download only for a document or audio file the API says may be downloaded, never for a picture", () => {
    expect(resourceActions(resource({ media: PDF_MEDIA as never, capabilities: { canDownload: true } }), staff).download).toBe(true);
    expect(resourceActions(resource({ media: PDF_MEDIA as never, capabilities: { canDownload: false } }), staff).download).toBe(false);
    expect(resourceActions(resource({ media: IMAGE_MEDIA as never, capabilities: { canDownload: true } }), staff).download).toBe(false);
    expect(resourceActions(resource({ capabilities: { canDownload: true } }), staff).download).toBe(false);
  });
});

describe("categories", () => {
  const list = [category("c", "Child", { parentId: "p", sortOrder: 1 }), category("p", "Parent", { sortOrder: 0 }), category("q", "Other", { sortOrder: 2 }), category("orphan", "Orphan", { parentId: "missing", sortOrder: 3 })];

  it("lists a parent and then its children, with depth", () => {
    expect(categoryOptions(list, "en").map((o) => [o.label, o.depth])).toEqual([
      ["Parent", 0],
      ["Child", 1],
      ["Other", 0],
      ["Orphan", 0],
    ]);
  });

  it("names a category in the viewer's language, else English, else the first", () => {
    expect(localizedName({ am: "ሀ", en: "A" }, "am")).toBe("ሀ");
    expect(localizedName({ en: "A" }, "am")).toBe("A");
    expect(localizedName({ fr: "B" }, "am")).toBe("B");
    expect(localizedName(undefined, "en")).toBe("");
  });

  it("survives a loop in the parent ids", () => {
    const loop = [category("a", "A", { parentId: "b" }), category("b", "B", { parentId: "a" })];
    expect(categoryOptions(loop, "en")).toEqual([]);
  });
});

describe("collections", () => {
  it("lets the owner edit and delete, and a manager delete a school-visible one", () => {
    expect(collectionActions(collection({ mine: true }), { canManage: false, canContribute: true })).toEqual({ edit: true, delete: true });
    expect(collectionActions(collection({ mine: false, visibility: "SCHOOL" }), { canManage: true, canContribute: true })).toEqual({ edit: false, delete: true });
    expect(collectionActions(collection({ mine: false, visibility: "PRIVATE" }), { canManage: true, canContribute: true })).toEqual({ edit: false, delete: false });
    expect(collectionActions(collection({ mine: false, visibility: "SCHOOL" }), { canManage: false, canContribute: true })).toEqual({ edit: false, delete: false });
  });

  it("moves an item up or down and stops at the ends", () => {
    expect(moveItem(["a", "b", "c"], 1, -1)).toEqual(["b", "a", "c"]);
    expect(moveItem(["a", "b", "c"], 1, 1)).toEqual(["a", "c", "b"]);
    expect(moveItem(["a", "b", "c"], 0, -1)).toEqual(["a", "b", "c"]);
    expect(moveItem(["a", "b", "c"], 2, 1)).toEqual(["a", "b", "c"]);
  });
});

describe("answers", () => {
  it("knows the library is off from the API's own code", () => {
    expect(isFeatureOff(new ApiRequestError(403, { code: "library.feature_disabled" } as never))).toBe(true);
    expect(isFeatureOff(new ApiRequestError(403, { code: "library.edit_denied" } as never))).toBe(false);
    expect(isNothingHere(new ApiRequestError(404))).toBe(true);
    expect(isNothingHere(new ApiRequestError(500))).toBe(false);
  });

  it("falls back to a known value so a label always exists", () => {
    expect(knownOr("NOTES", ["NOTES", "BOOK"], "BOOK")).toBe("NOTES");
    expect(knownOr("NEW_KIND", ["NOTES", "BOOK"], "BOOK")).toBe("BOOK");
  });
});

describe("the menu entry", () => {
  const teacher: MeLike = { scopes: [], memberships: [{ type: "TEACHER", schoolSlug: "sunrise" }] };
  const student: MeLike = { scopes: [], memberships: [{ type: "STUDENT", schoolSlug: "sunrise" }] };
  const libraryManager: MeLike = { scopes: [{ scope: { type: "SCHOOL" }, schoolSlug: "sunrise", permissions: ["school.library.manage"] }] };

  it("appears only where the school has the library on and the person works at the school", () => {
    expect(navItems(schoolAccess(teacher, "sunrise"))).not.toContain("library");
    expect(navItems(schoolAccess(teacher, "sunrise"), { libraryEnabled: false })).not.toContain("library");
    expect(navItems(schoolAccess(teacher, "sunrise"), { libraryEnabled: true })).toContain("library");
    expect(navItems(schoolAccess(libraryManager, "sunrise"), { libraryEnabled: true })).toContain("library");
    expect(navItems(schoolAccess(student, "sunrise"), { libraryEnabled: true })).not.toContain("library");
    expect(canOpenLibrary(schoolAccess(student, "sunrise"))).toBe(false);
  });
});

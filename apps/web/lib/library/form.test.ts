import { describe, expect, it } from "vitest";
import { allowedMimeTypesFor, buildCreateBody, buildUpdateBody, formFromResource, formProblems, hasChanges, initialForm, MAX_TITLE, needsRightsAgain, submissionFingerprint, withType, type ResourceFormState } from "./form";
import { capabilities, PDF_MEDIA, resource } from "./fixtures";

const caps = capabilities();

describe("a new resource", () => {
  it("starts as notes and asks for a title", () => {
    const form = initialForm(caps);
    expect(form.resourceType).toBe("NOTES");
    expect(form.contentMode).toBe("file");
    expect(formProblems(form, caps)).toEqual(["titleRequired"]);
    expect(formProblems({ ...form, title: "x".repeat(MAX_TITLE + 1) }, caps)).toEqual(["titleTooLong"]);
  });

  it("sends only what was filled in, as a draft with the licence and the attestation", () => {
    const form = { ...initialForm(caps), title: "  Fractions ", description: "  ", gradeLevelId: "g1", licenseType: "CC_BY", rightsConfirmed: true, media: { mediaId: "m1", kind: "DOCUMENT", mimeType: "application/pdf" } };
    expect(buildCreateBody(form, false)).toEqual({ title: "Fractions", resourceType: "NOTES", licenseType: "CC_BY", mediaId: "m1", gradeLevelId: "g1", rightsConfirmed: true });
  });

  it("gives the whole school as the owner only to people who may choose", () => {
    const form = { ...initialForm(caps), title: "A", ownerType: "SCHOOL" as const };
    expect(buildCreateBody(form, false).ownerType).toBeUndefined();
    expect(buildCreateBody(form, true).ownerType).toBe("SCHOOL");
  });

  it("makes a video or a web page a link, drops a file and refuses an unsafe address", () => {
    let form: ResourceFormState = { ...initialForm(caps), title: "Lesson", media: { mediaId: "m1", kind: "DOCUMENT", mimeType: "application/pdf" } };
    form = withType(form, "VIDEO");
    expect(form).toMatchObject({ contentMode: "link", media: null });
    expect(formProblems({ ...form, externalUrl: "javascript:alert(1)" }, caps)).toEqual(["urlInvalid"]);
    expect(formProblems({ ...form, externalUrl: "https://example.org/v" }, caps)).toEqual([]);
    expect(buildCreateBody({ ...form, externalUrl: " https://example.org/v " }, false)).toMatchObject({ externalUrl: "https://example.org/v", resourceType: "VIDEO" });
    expect(buildCreateBody({ ...form, externalUrl: "https://example.org/v" }, false).mediaId).toBeUndefined();
  });

  it("allows downloads only with an open licence and an uploaded file", () => {
    const base = { ...initialForm(caps), title: "A", downloadable: true };
    expect(formProblems(base, caps)).toEqual(["downloadNeedsOpenLicense", "downloadNeedsFile"]);
    const ok = { ...base, licenseType: "OWNED", media: { mediaId: "m1", kind: "DOCUMENT", mimeType: "application/pdf" } };
    expect(formProblems(ok, caps)).toEqual([]);
    expect(buildCreateBody(ok, false).downloadable).toBe(true);
  });

  it("offers file types by kind of resource", () => {
    expect(allowedMimeTypesFor("AUDIO")).toEqual(["audio/mpeg", "audio/ogg", "audio/wav"]);
    expect(allowedMimeTypesFor("PDF")).toEqual(["application/pdf"]);
    expect(allowedMimeTypesFor("NOTES")).toContain("image/png");
    expect(allowedMimeTypesFor("NOTES")).not.toContain("audio/mpeg");
  });

  it("keeps one fingerprint for one body (the same Idempotency-Key is reused while a create is retried)", () => {
    const a = buildCreateBody({ ...initialForm(caps), title: "A" }, false);
    const b = buildCreateBody({ ...initialForm(caps), title: "A" }, false);
    expect(submissionFingerprint(a)).toBe(submissionFingerprint(b));
    expect(submissionFingerprint(a)).not.toBe(submissionFingerprint({ ...a, title: "B" }));
  });
});

describe("editing a resource", () => {
  const published = resource({ status: "PUBLISHED", media: PDF_MEDIA as never, licenseType: "OWNED", gradeLevelId: "g1", description: "Old", version: 7 });

  it("sends nothing when nothing changed", () => {
    const body = buildUpdateBody(formFromResource(published), published);
    expect(body).toEqual({});
    expect(hasChanges(body)).toBe(false);
  });

  it("sends only the changed fields with the version the person saw", () => {
    const form = { ...formFromResource(published), title: "New title" };
    expect(buildUpdateBody(form, published)).toEqual({ title: "New title", expectedVersion: 7 });
  });

  it("names an emptied field in clear and a changed one by value", () => {
    const form = { ...formFromResource(published), gradeLevelId: "", description: "New" };
    expect(buildUpdateBody(form, published)).toEqual({ description: "New", clear: ["gradeLevelId"], expectedVersion: 7 });
  });

  it("asks for the attestation again when a published resource changes its file, link or licence", () => {
    const form = formFromResource(published);
    expect(needsRightsAgain(form, published)).toBe(false);
    expect(needsRightsAgain({ ...form, licenseType: "CC_BY" }, published)).toBe(true);
    expect(needsRightsAgain({ ...form, media: { mediaId: "m2", kind: "DOCUMENT", mimeType: "application/pdf" } }, published)).toBe(true);
    expect(needsRightsAgain({ ...form, licenseType: "CC_BY" }, resource({ status: "DRAFT", licenseType: "OWNED" }))).toBe(false);
    expect(formProblems({ ...form, licenseType: "CC_BY" }, caps, published)).toContain("rightsRequired");
    expect(formProblems({ ...form, licenseType: "CC_BY", rightsConfirmed: true }, caps, published)).not.toContain("rightsRequired");
    expect(buildUpdateBody({ ...form, licenseType: "CC_BY", rightsConfirmed: true }, published)).toMatchObject({ licenseType: "CC_BY", rightsConfirmed: true, expectedVersion: 7 });
  });

  it("replaces a file with a link", () => {
    const form = { ...formFromResource(published), contentMode: "link" as const, media: null, externalUrl: "https://example.org/x" };
    expect(buildUpdateBody(form, published)).toMatchObject({ externalUrl: "https://example.org/x" });
  });
});

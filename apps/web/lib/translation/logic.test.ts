import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { areaOn, defaultTarget, failureOf, fromItemView, fromTextView, labelOf, providerKey, sameLanguage, targetLanguages } from "./logic";

const AREAS = { feed: true, messaging: true, announcements: true, calendar: false, assignments: true };
const caps = (over: object = {}) => ({ provider: "google", languages: ["xx", "yy", "zz"], defaultLanguage: "yy", areas: AREAS, ...over });

describe("whether anything is offered", () => {
  it("offers an area only when a provider is configured and the area is on", () => {
    expect(areaOn(caps(), "feed")).toBe(true);
    expect(areaOn(caps(), "calendar")).toBe(false);
    expect(areaOn(caps({ provider: null }), "feed")).toBe(false);
    expect(areaOn(caps({ provider: "" }), "feed")).toBe(false);
    expect(areaOn(undefined, "feed")).toBe(false);
    expect(areaOn(caps({ areas: null }), "feed")).toBe(false);
  });

  it("lists no language at all (show nothing) when the area is off or there is no provider", () => {
    expect(targetLanguages(caps(), "calendar")).toEqual([]);
    expect(targetLanguages(caps({ provider: null, areas: { ...AREAS, calendar: true } }), "calendar")).toEqual([]);
    expect(defaultTarget(caps({ provider: null }), "feed")).toBeNull();
  });
});

describe("the languages of the menu", () => {
  it("puts the reader's default first and keeps the API's order otherwise", () => {
    expect(targetLanguages(caps(), "feed")).toEqual(["yy", "xx", "zz"]);
    expect(defaultTarget(caps(), "feed")).toBe("yy");
  });

  it("leaves out the language the text was written in, also when only the region differs", () => {
    expect(targetLanguages(caps(), "feed", "xx")).toEqual(["yy", "zz"]);
    expect(targetLanguages(caps(), "feed", "YY-QQ")).toEqual(["xx", "zz"]);
  });

  it("falls back to the first offered language when the default is the source language or missing", () => {
    expect(defaultTarget(caps(), "feed", "yy")).toBe("xx");
    expect(defaultTarget(caps({ defaultLanguage: null }), "feed")).toBe("xx");
    expect(defaultTarget(caps({ defaultLanguage: "qq" }), "feed")).toBe("xx");
  });

  it("offers a single target when the country has two languages and the text is in one of them", () => {
    expect(targetLanguages(caps({ languages: ["xx", "yy"] }), "feed", "yy")).toEqual(["xx"]);
    expect(targetLanguages(caps({ languages: ["xx"] }), "feed", "xx")).toEqual([]);
  });

  it("drops duplicates and blanks", () => {
    expect(targetLanguages(caps({ languages: ["xx", "xx-QQ", "", "yy"], defaultLanguage: null }), "feed")).toEqual(["xx", "yy"]);
    expect(sameLanguage("xx", null)).toBe(false);
  });
});

describe("the label of a translation", () => {
  it("names a person's translation as the school's", () => {
    expect(labelOf({ machineTranslated: false, provider: null, sourceLanguage: "xx" })).toEqual({ kind: "human" });
  });

  it("names the provider and the detected language of a machine translation", () => {
    expect(labelOf({ machineTranslated: true, provider: "openai", sourceLanguage: "xx" })).toEqual({ kind: "from", sourceLanguage: "xx", provider: "openai" });
    expect(labelOf({ machineTranslated: true, provider: null, sourceLanguage: null }, "google")).toEqual({ kind: "machine", provider: "google" });
  });

  it("calls a provider the catalog does not know 'other'", () => {
    expect(providerKey("Google")).toBe("google");
    expect(providerKey("deepl")).toBe("other");
    expect(providerKey(null)).toBe("other");
    expect(labelOf({ machineTranslated: true, provider: "acme" })).toEqual({ kind: "machine", provider: "other" });
  });
});

describe("answers in one shape", () => {
  it("reads a text answer and an item answer", () => {
    expect(fromTextView({ text: "hello", targetLanguage: "xx", sourceLanguage: "yy", provider: "google" })).toEqual({
      body: "hello",
      sourceLanguage: "yy",
      targetLanguage: "xx",
      machineTranslated: true,
      provider: "google",
    });
    expect(fromTextView({ text: "hi", targetLanguage: "xx", machineTranslated: false }).machineTranslated).toBe(false);
    expect(fromItemView({ title: "T", targetLanguage: "xx", machineTranslated: false })).toEqual({
      title: "T",
      body: null,
      sourceLanguage: null,
      targetLanguage: "xx",
      machineTranslated: false,
      provider: null,
    });
  });
});

describe("failures", () => {
  const problem = (status: number, detail: string) => ({ type: "about:blank", title: "t", status, detail, code: "translation.unavailable" });

  it("shows the API's sentence and, for 429 only, the seconds to wait", () => {
    expect(failureOf(new ApiRequestError(503, problem(503, "Not now."), 30))).toEqual({ detail: "Not now.", retryAfter: null });
    expect(failureOf(new ApiRequestError(429, problem(429, "Too many."), 42))).toEqual({ detail: "Too many.", retryAfter: 42 });
    expect(failureOf(new ApiRequestError(429, problem(429, "Too many.")))).toEqual({ detail: "Too many.", retryAfter: null });
  });

  it("has nothing to say about an error that is not the API's", () => {
    expect(failureOf(new Error("network"))).toEqual({ detail: null, retryAfter: null });
    expect(failureOf(new ApiRequestError(500))).toEqual({ detail: null, retryAfter: null });
  });
});

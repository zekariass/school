import { describe, expect, it } from "vitest";
import {
  DATA_SAVER_STORAGE_KEY,
  NO_HINTS,
  hintsAskToSave,
  imageVariant,
  linkPrefetch,
  offersFullQuality,
  parseStoredChoice,
  resolveDataSaver,
  scaleInterval,
  serializeChoice,
  type DataSaverHints,
} from "./data-saver";

const ASKS: DataSaverHints = { saveData: true, prefersReducedData: null };
const ASKS_MEDIA: DataSaverHints = { saveData: null, prefersReducedData: true };
const SILENT: DataSaverHints = { saveData: false, prefersReducedData: false };

describe("where the preference comes from", () => {
  // One row per case: what is stored, what the browser hints, the outcome. The person's own choice always wins.
  it.each([
    ["nothing saved, no hint", null, NO_HINTS, false],
    ["nothing saved, Save-Data on", null, ASKS, true],
    ["nothing saved, prefers-reduced-data", null, ASKS_MEDIA, true],
    ["nothing saved, the browser says no", null, SILENT, false],
    ["saved on, no hint", "1", NO_HINTS, true],
    ["saved on, the browser says no", "1", SILENT, true],
    ["saved off, Save-Data on (own choice wins)", "0", ASKS, false],
    ["saved off, prefers-reduced-data (own choice wins)", "0", ASKS_MEDIA, false],
    ["a damaged value counts as no choice (hint off)", "yes", NO_HINTS, false],
    ["a damaged value counts as no choice (hint on)", "yes", ASKS, true],
    ["an empty value counts as no choice", "", ASKS, true],
  ] as const)("%s", (_name, stored, hints, expected) => {
    expect(resolveDataSaver({ stored, hints })).toBe(expected);
  });

  it("a hint from either source turns it on", () => {
    expect(hintsAskToSave(NO_HINTS)).toBe(false);
    expect(hintsAskToSave(ASKS)).toBe(true);
    expect(hintsAskToSave(ASKS_MEDIA)).toBe(true);
    expect(hintsAskToSave(SILENT)).toBe(false);
  });
});

describe("the stored choice", () => {
  it("is one plain boolean under one key, with no personal data", () => {
    expect(DATA_SAVER_STORAGE_KEY).toBe("school.dataSaver");
    expect(serializeChoice(true)).toBe("1");
    expect(serializeChoice(false)).toBe("0");
  });

  it("round-trips and ignores anything else", () => {
    expect(parseStoredChoice(serializeChoice(true))).toBe(true);
    expect(parseStoredChoice(serializeChoice(false))).toBe(false);
    for (const raw of [null, undefined, "", "true", "on", "2", "{}", " 1"]) expect(parseStoredChoice(raw)).toBeNull();
  });
});

describe("which picture a screen gets", () => {
  // requested -> [normal, saver on, saver on after "Load full quality"]
  it.each([
    ["THUMB", "THUMB", "THUMB", "THUMB"],
    ["SMALL", "SMALL", "THUMB", "THUMB"],
    ["MEDIUM", "MEDIUM", "SMALL", "MEDIUM"],
  ] as const)("%s: normal %s, data saver %s, full quality %s", (requested, normal, saver, full) => {
    expect(imageVariant({ requested, saver: false })).toBe(normal);
    expect(imageVariant({ requested, saver: false, fullQuality: true })).toBe(normal);
    expect(imageVariant({ requested, saver: true })).toBe(saver);
    expect(imageVariant({ requested, saver: true, fullQuality: true })).toBe(full);
  });

  it("offers the full picture only for a viewer under the data saver, once", () => {
    expect(offersFullQuality({ requested: "MEDIUM", saver: true })).toBe(true);
    expect(offersFullQuality({ requested: "MEDIUM", saver: true, fullQuality: true })).toBe(false);
    expect(offersFullQuality({ requested: "MEDIUM", saver: false })).toBe(false);
    expect(offersFullQuality({ requested: "SMALL", saver: true })).toBe(false);
    expect(offersFullQuality({ requested: "THUMB", saver: true })).toBe(false);
  });
});

describe("links and polling", () => {
  it("does not prefetch under the preference, nor before it is known", () => {
    expect(linkPrefetch({ saver: false, ready: true })).toBeUndefined();
    expect(linkPrefetch({ saver: true, ready: true })).toBe(false);
    expect(linkPrefetch({ saver: false, ready: false })).toBe(false);
    expect(linkPrefetch({ saver: true, ready: false })).toBe(false);
  });

  it("doubles a polling interval and leaves 'no polling' alone", () => {
    expect(scaleInterval(5_000, false)).toBe(5_000);
    expect(scaleInterval(5_000, true)).toBe(10_000);
    expect(scaleInterval(60_000, true)).toBe(120_000);
    expect(scaleInterval(false, true)).toBe(false);
    expect(scaleInterval(undefined, true)).toBeUndefined();
  });
});

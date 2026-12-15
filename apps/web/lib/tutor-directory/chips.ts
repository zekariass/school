/**
 * The chips above the directory's results: one per filter the last search was sent with, each removable. Pure: the words
 * of a chip come from the screen, which knows the language. A chip is built from the **search that was sent** (never from
 * what is typed in the form since), and removing it takes that filter out of the search and out of the form together, so
 * the page and the results never disagree.
 */
import type { FilterDraft, SearchParams } from "./view";

export type ChipId = "q" | "subject" | "level" | "language" | "area" | "delivery" | "teaching" | "media" | "length" | "age" | "price" | "day" | "time" | "accepting";

/** The chips of a search, in the order of the form. */
export function chipIds(params: SearchParams): ChipId[] {
  const ids: ChipId[] = [];
  if (params.q) ids.push("q");
  if (params.subjectId) ids.push("subject");
  if (params.levelId) ids.push("level");
  if (params.language) ids.push("language");
  if (params.deliveryMode) ids.push("delivery");
  if (params.areaId) ids.push("area");
  if (params.mediaFormat) ids.push("media");
  if (params.teachingType) ids.push("teaching");
  if (params.duration !== undefined) ids.push("length");
  if (params.ageGroup) ids.push("age");
  if (params.minPrice !== undefined || params.maxPrice !== undefined) ids.push("price");
  if (params.day !== undefined) ids.push("day");
  if (params.timeFrom && params.timeTo) ids.push("time");
  if (params.acceptingOnly) ids.push("accepting");
  return ids;
}

/** The search without one chip's filter(s). A place only counts for home lessons, so it goes with the delivery choice. */
export function paramsWithout(params: SearchParams, id: ChipId): SearchParams {
  const next: SearchParams = { ...params };
  switch (id) {
    case "q":
      delete next.q;
      break;
    case "subject":
      delete next.subjectId;
      break;
    case "level":
      delete next.levelId;
      break;
    case "language":
      delete next.language;
      break;
    case "delivery":
      delete next.deliveryMode;
      delete next.areaId;
      break;
    case "area":
      delete next.areaId;
      break;
    case "media":
      delete next.mediaFormat;
      break;
    case "teaching":
      delete next.teachingType;
      break;
    case "length":
      delete next.duration;
      break;
    case "age":
      delete next.ageGroup;
      break;
    case "price":
      delete next.minPrice;
      delete next.maxPrice;
      delete next.currencyCode;
      break;
    case "day":
      delete next.day;
      break;
    case "time":
      delete next.timeFrom;
      delete next.timeTo;
      break;
    case "accepting":
      delete next.acceptingOnly;
      break;
  }
  return next;
}

/** The form without the same chip's fields, so what is typed matches what was removed. */
export function draftWithout(draft: FilterDraft, id: ChipId): FilterDraft {
  switch (id) {
    case "q":
      return { ...draft, q: "" };
    case "subject":
      return { ...draft, subjectId: "" };
    case "level":
      return { ...draft, levelId: "" };
    case "language":
      return { ...draft, language: "" };
    case "delivery":
      return { ...draft, deliveryMode: "", areaId: "" };
    case "area":
      return { ...draft, areaId: "" };
    case "media":
      return { ...draft, mediaFormat: "" };
    case "teaching":
      return { ...draft, teachingType: "" };
    case "length":
      return { ...draft, duration: "" };
    case "age":
      return { ...draft, ageGroup: "" };
    case "price":
      return { ...draft, minPrice: "", maxPrice: "" };
    case "day":
      return { ...draft, day: "" };
    case "time":
      return { ...draft, timeFrom: "", timeTo: "" };
    case "accepting":
      return { ...draft, acceptingOnly: false };
  }
}

/** Whether removing this chip also empties the chosen area (a place belongs to home lessons). */
export function clearsArea(id: ChipId): boolean {
  return id === "area" || id === "delivery";
}

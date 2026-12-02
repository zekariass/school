import type { components } from "@school/api-client";

type S = components["schemas"];

export type LibraryResource = S["LibraryResource"];
export type LibraryResourceCapabilities = S["LibraryResourceCapabilities"];
export type LibraryStatus = LibraryResource["status"];
export type LibraryCapabilities = S["LibraryCapabilities"];
export type LibraryCategory = S["LibraryCategory"];
export type LibraryCollection = S["LibraryCollection"];
export type LibraryCollectionDetail = S["LibraryCollectionDetail"];
export type CollectionVisibility = LibraryCollection["visibility"];
export type ResourceCreate = S["LibraryResourceRequest"];
export type ResourceUpdate = S["LibraryResourceUpdate"];
export type AccessRule = S["LibraryAccessRule"];
export type AccessRuleRequest = S["LibraryAccessRuleRequest"];
export type RuleType = NonNullable<AccessRuleRequest["type"]>;
export type Objective = S["CurriculumObjective"];
export type ObjectiveTag = S["CurriculumObjectiveTag"];
export type MediaSummary = S["MediaSummary"];

/** The audience roles of an access rule. TEACHER means the school's staff. */
export const AUDIENCE_ROLES = ["STUDENT", "TEACHER", "GUARDIAN"] as const;
export type AudienceRole = (typeof AUDIENCE_ROLES)[number];

/** The statuses a person may filter the list by (the API shows drafts, archived and taken-down ones only to their creator and the managers). */
export const LIST_STATUSES = ["PUBLISHED", "DRAFT", "ARCHIVED", "TAKEN_DOWN"] as const;

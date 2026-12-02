import type { components } from "@school/api-client";

type S = components["schemas"];

export type EducationSystem = S["CurriculumEducationSystem"];
export type EducationSystemDetail = S["CurriculumEducationSystemDetail"];
export type EducationSystemChoice = S["CurriculumEducationSystemChoice"];
export type PlatformVersion = S["CurriculumPlatformVersion"];
export type SchoolVersion = S["CurriculumVersion"];
export type Level = S["CurriculumLevel"];
export type Subject = S["CurriculumSubject"];
export type Topic = S["CurriculumTopic"];
export type Objective = S["CurriculumObjective"];
export type ObjectiveType = Objective["objectiveType"];
export type VersionStatus = PlatformVersion["status"];
export type ImportReport = S["CurriculumImportReport"];
export type ImportProblem = S["CurriculumImportProblem"];
export type ImportTally = S["CurriculumImportTally"];
export type ImportRun = S["CurriculumImportRun"];
export type Adoption = S["CurriculumAdoption"];
export type Capabilities = S["CurriculumCapabilities"];
export type Mappings = S["CurriculumMappings"];
export type GradeMapping = S["CurriculumGradeLevelMapping"];
export type SubjectMapping = S["CurriculumSubjectMapping"];
export type Mastery = S["CurriculumMastery"];
export type Evidence = S["CurriculumEvidence"];
export type MasteryLevel = S["RecordMasteryRequest"]["level"];
export type EvidenceSource = Evidence["source"];

export type CreateVersion = S["CreateCurriculumVersionRequest"];
export type UpdateVersion = S["UpdateCurriculumVersionRequest"];
export type CloneVersion = S["CloneCurriculumVersionRequest"];
export type CreateSystem = S["CreateCurriculumEducationSystemRequest"];
export type UpdateSystem = S["UpdateCurriculumEducationSystemRequest"];
export type CreateLevel = S["CreateCurriculumLevelRequest"];
export type UpdateLevel = S["UpdateCurriculumLevelRequest"];
export type CreateSubject = S["CreateCurriculumSubjectRequest"];
export type UpdateSubject = S["UpdateCurriculumSubjectRequest"];
export type CreateTopic = S["CreateCurriculumTopicRequest"];
export type UpdateTopic = S["UpdateCurriculumTopicRequest"];
export type CreateObjective = S["CreateCurriculumObjectiveRequest"];
export type UpdateObjective = S["UpdateCurriculumObjectiveRequest"];

/** A text kept per language (the API sends and takes whole maps; the client chooses the language). */
export type Texts = Readonly<Record<string, string>>;

export const VERSION_STATUSES = ["DRAFT", "ACTIVE", "RETIRED"] as const satisfies readonly VersionStatus[];
export const OBJECTIVE_TYPES = ["OBJECTIVE", "COMPETENCY", "STANDARD"] as const satisfies readonly ObjectiveType[];
/** From the lowest to the highest (the order the five steps are drawn in). */
export const MASTERY_LEVELS = ["NOT_STARTED", "EMERGING", "DEVELOPING", "PROFICIENT", "MASTERED"] as const satisfies readonly MasteryLevel[];
export const EVIDENCE_SOURCES = ["ASSESSMENT_RESULT", "QUIZ_ATTEMPT", "PORTFOLIO_ITEM"] as const satisfies readonly EvidenceSource[];

/** Limits the API enforces (its request records): the form checks them first and the API decides again. */
export const LIMITS = {
  basisNote: 500,
  name: 200,
  description: 2000,
  systemName: 200,
  versionLabel: 60,
  versionName: 200,
  source: 500,
  owner: 300,
  license: 300,
  standardReference: 200,
  /** Longest code of a level or subject (topics and objectives take 60). */
  code: 40,
  longCode: 60,
  /** The size of one CSV import the API accepts. */
  importBytes: 10 * 1024 * 1024,
  searchMin: 2,
  searchMax: 100,
} as const;

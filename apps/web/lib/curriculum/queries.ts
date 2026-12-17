/**
 * The curriculum (M16b). The platform editor works on reference data (no personal data), but a student's mastery, the
 * basis note and the evidence are children's data: everything lives in TanStack memory only, briefly (`CURRICULUM_GC_MS`;
 * a mutation `gcTime: 0`), under one root (`curriculum`), and never in storage, an address, a title, a toast or a log.
 * Keys hold ids and plain filters only.
 */
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type {
  CloneVersion,
  CreateLevel,
  CreateObjective,
  CreateSubject,
  CreateSystem,
  CreateTopic,
  CreateVersion,
  MasteryLevel,
  UpdateLevel,
  UpdateObjective,
  UpdateSubject,
  UpdateSystem,
  UpdateTopic,
  UpdateVersion,
} from "./types";

/** How long what a screen read stays in memory after the screen is left (three minutes). */
export const CURRICULUM_GC_MS = 3 * 60_000;
/** The page size of the lists ("Load more") and of the picker. */
export const CURRICULUM_PAGE = 25;
const TREE_PAGE = 100;

export interface TopicScope {
  subjectId?: string;
  levelId?: string;
  parentTopicId?: string;
}

export interface VersionFilters {
  educationSystemId?: string;
  status?: string;
}

export interface SearchScope {
  versionId?: string;
  subjectId?: string;
  levelId?: string;
}

/** Query keys. Everything under one root (`curriculum`), in memory only. */
export const ck = {
  all: ["curriculum"] as const,
  // The platform editor.
  systems: ["curriculum", "platform", "systems"] as const,
  versions: (filters: VersionFilters) => ["curriculum", "platform", "versions", filters] as const,
  versionsAll: ["curriculum", "platform", "versions"] as const,
  version: (versionId: string) => ["curriculum", "platform", "version", versionId] as const,
  levels: (versionId: string) => ["curriculum", "platform", "version", versionId, "levels"] as const,
  subjects: (versionId: string) => ["curriculum", "platform", "version", versionId, "subjects"] as const,
  topics: (versionId: string, scope: TopicScope) => ["curriculum", "platform", "version", versionId, "topics", scope] as const,
  objectives: (versionId: string, topicId: string) => ["curriculum", "platform", "version", versionId, "objectives", topicId] as const,
  content: (versionId: string) => ["curriculum", "platform", "version", versionId] as const,
  imports: (versionId: string) => ["curriculum", "platform", "version", versionId, "imports"] as const,
  languages: ["curriculum", "reference", "languages"] as const,
  countries: ["curriculum", "reference", "countries"] as const,
  // A school's side (adoption, mapping, the picker).
  capabilities: (schoolId: string) => ["curriculum", schoolId, "capabilities"] as const,
  schoolVersions: (schoolId: string) => ["curriculum", schoolId, "versions"] as const,
  schoolLevels: (schoolId: string, versionId: string) => ["curriculum", schoolId, "version", versionId, "levels"] as const,
  schoolSubjects: (schoolId: string, versionId: string) => ["curriculum", schoolId, "version", versionId, "subjects"] as const,
  schoolTopics: (schoolId: string, versionId: string, scope: TopicScope) => ["curriculum", schoolId, "version", versionId, "topics", scope] as const,
  schoolObjectives: (schoolId: string, versionId: string, topicId: string) => ["curriculum", schoolId, "version", versionId, "objectives", topicId] as const,
  search: (schoolId: string, text: string, scope: SearchScope) => ["curriculum", schoolId, "search", text, scope] as const,
  availability: (schoolId: string, studentId: string) => ["curriculum", schoolId, "student", studentId, "availability"] as const,
  adoptions: (schoolId: string) => ["curriculum", schoolId, "adoptions"] as const,
  systemChoices: (schoolId: string) => ["curriculum", schoolId, "system-choices"] as const,
  mappings: (schoolId: string) => ["curriculum", schoolId, "mappings"] as const,
  // A student's progress (children's data).
  mastery: (schoolId: string, studentId: string, subjectId: string | null) => ["curriculum", schoolId, "student", studentId, "mastery", subjectId] as const,
  evidence: (schoolId: string, studentId: string, subjectId: string | null) => ["curriculum", schoolId, "student", studentId, "evidence", subjectId] as const,
};

const api = () => getBrowserApi();
const withKey = (key: string) => ({ "Idempotency-Key": key });

// --- the platform editor: systems and versions ---------------------------------------------------------------------

export const fetchSystems = async (cursor?: string) =>
  unwrap(await api().GET("/api/v1/platform/curriculum/systems", { params: { query: { cursor, limit: TREE_PAGE } } }));

export const createSystem = async (body: CreateSystem, key: string) =>
  unwrap(await api().POST("/api/v1/platform/curriculum/systems", { body, headers: withKey(key) }));

export const updateSystem = async (systemId: string, body: UpdateSystem) =>
  unwrap(await api().PATCH("/api/v1/platform/curriculum/systems/{systemId}", { params: { path: { systemId } }, body }));

export const fetchPlatformVersions = async (filters: VersionFilters, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/platform/curriculum/versions", {
      params: { query: { educationSystemId: filters.educationSystemId || undefined, status: filters.status || undefined, cursor, limit: CURRICULUM_PAGE } },
    }),
  );

export const fetchPlatformVersion = async (versionId: string) =>
  unwrap(await api().GET("/api/v1/platform/curriculum/versions/{versionId}", { params: { path: { versionId } } }));

export const createVersion = async (body: CreateVersion, key: string) =>
  unwrap(await api().POST("/api/v1/platform/curriculum/versions", { body, headers: withKey(key) }));

export const updateVersion = async (versionId: string, body: UpdateVersion) =>
  unwrap(await api().PATCH("/api/v1/platform/curriculum/versions/{versionId}", { params: { path: { versionId } }, body }));

export const cloneVersion = async (versionId: string, body: CloneVersion, key: string) =>
  unwrap(await api().POST("/api/v1/platform/curriculum/versions/{versionId}/clone", { params: { path: { versionId } }, body, headers: withKey(key) }));

export const activateVersion = async (versionId: string) =>
  unwrap(await api().POST("/api/v1/platform/curriculum/versions/{versionId}/activate", { params: { path: { versionId } } }));

export const retireVersion = async (versionId: string, effectiveTo?: string) =>
  unwrap(await api().POST("/api/v1/platform/curriculum/versions/{versionId}/retire", { params: { path: { versionId } }, body: effectiveTo ? { effectiveTo } : {} }));

export const deleteVersion = async (versionId: string) =>
  ensureOk(await api().DELETE("/api/v1/platform/curriculum/versions/{versionId}", { params: { path: { versionId } } }));

// --- the platform editor: content ----------------------------------------------------------------------------------

export const fetchPlatformLevels = async (versionId: string) =>
  unwrap(await api().GET("/api/v1/platform/curriculum/versions/{versionId}/levels", { params: { path: { versionId } } }));

export const fetchPlatformSubjects = async (versionId: string) =>
  unwrap(await api().GET("/api/v1/platform/curriculum/versions/{versionId}/subjects", { params: { path: { versionId } } }));

export const fetchPlatformTopics = async (versionId: string, scope: TopicScope, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/platform/curriculum/versions/{versionId}/topics", {
      params: { path: { versionId }, query: { ...scope, cursor, limit: TREE_PAGE } },
    }),
  );

export const fetchPlatformObjectives = async (versionId: string, topicId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/platform/curriculum/versions/{versionId}/objectives", {
      params: { path: { versionId }, query: { topicId, cursor, limit: TREE_PAGE } },
    }),
  );

export const createLevel = async (versionId: string, body: CreateLevel, key: string) =>
  unwrap(await api().POST("/api/v1/platform/curriculum/versions/{versionId}/levels", { params: { path: { versionId } }, body, headers: withKey(key) }));
export const updateLevel = async (levelId: string, body: UpdateLevel) =>
  ensureOk(await api().PATCH("/api/v1/platform/curriculum/levels/{levelId}", { params: { path: { levelId } }, body }));
export const deleteLevel = async (levelId: string) =>
  ensureOk(await api().DELETE("/api/v1/platform/curriculum/levels/{levelId}", { params: { path: { levelId } } }));

export const createSubject = async (versionId: string, body: CreateSubject, key: string) =>
  unwrap(await api().POST("/api/v1/platform/curriculum/versions/{versionId}/subjects", { params: { path: { versionId } }, body, headers: withKey(key) }));
export const updateSubject = async (subjectId: string, body: UpdateSubject) =>
  ensureOk(await api().PATCH("/api/v1/platform/curriculum/subjects/{subjectId}", { params: { path: { subjectId } }, body }));
export const deleteSubject = async (subjectId: string) =>
  ensureOk(await api().DELETE("/api/v1/platform/curriculum/subjects/{subjectId}", { params: { path: { subjectId } } }));

export const createTopic = async (versionId: string, body: CreateTopic, key: string) =>
  unwrap(await api().POST("/api/v1/platform/curriculum/versions/{versionId}/topics", { params: { path: { versionId } }, body, headers: withKey(key) }));
export const updateTopic = async (topicId: string, body: UpdateTopic) =>
  ensureOk(await api().PATCH("/api/v1/platform/curriculum/topics/{topicId}", { params: { path: { topicId } }, body }));
export const deleteTopic = async (topicId: string) =>
  ensureOk(await api().DELETE("/api/v1/platform/curriculum/topics/{topicId}", { params: { path: { topicId } } }));

export const createObjective = async (versionId: string, body: CreateObjective, key: string) =>
  unwrap(await api().POST("/api/v1/platform/curriculum/versions/{versionId}/objectives", { params: { path: { versionId } }, body, headers: withKey(key) }));
export const updateObjective = async (objectiveId: string, body: UpdateObjective) =>
  ensureOk(await api().PATCH("/api/v1/platform/curriculum/objectives/{objectiveId}", { params: { path: { objectiveId } }, body }));
export const deleteObjective = async (objectiveId: string) =>
  ensureOk(await api().DELETE("/api/v1/platform/curriculum/objectives/{objectiveId}", { params: { path: { objectiveId } } }));

// --- the import ----------------------------------------------------------------------------------------------------

/**
 * One CSV, as text. A dry run reads and plans and writes nothing; a commit writes everything only when not one row has a
 * problem. The file's text goes to the API in this one call and is kept nowhere (the caller drops it).
 */
export const importCsv = async (versionId: string, csv: string, dryRun: boolean) =>
  unwrap(
    await api().POST("/api/v1/platform/curriculum/versions/{versionId}/import", {
      params: { path: { versionId }, query: { dryRun } },
      body: csv,
      bodySerializer: (body: string) => body,
      headers: { "Content-Type": "text/csv" },
    }),
  );

export const fetchImportRuns = async (versionId: string) =>
  unwrap(await api().GET("/api/v1/platform/curriculum/versions/{versionId}/imports", { params: { path: { versionId } } }));

export const fetchLanguages = async () => unwrap(await api().GET("/api/v1/reference/languages"));

// --- a school: browse, search, adoption, mapping ------------------------------------------------------------------

export const fetchCapabilities = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/capabilities", { params: { path: { schoolId } } }));

/** The on/off fact a guardian may read for a child's school (404 for anybody else): it reads no level and is not audited. */
export const fetchProgressAvailability = async (schoolId: string, studentId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/students/{studentId}/progress-availability", { params: { path: { schoolId, studentId } } }));

export const fetchSchoolVersions = async (schoolId: string, includeRetired = false) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/versions", { params: { path: { schoolId }, query: { includeRetired } } }));

export const fetchSchoolLevels = async (schoolId: string, versionId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/levels", { params: { path: { schoolId, versionId } } }));

export const fetchSchoolSubjects = async (schoolId: string, versionId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/subjects", { params: { path: { schoolId, versionId } } }));

export const fetchSchoolTopics = async (schoolId: string, versionId: string, scope: TopicScope, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/topics", {
      params: { path: { schoolId, versionId }, query: { ...scope, cursor, limit: TREE_PAGE } },
    }),
  );

export const fetchSchoolObjectives = async (schoolId: string, versionId: string, topicId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/objectives", {
      params: { path: { schoolId, versionId }, query: { topicId, cursor, limit: TREE_PAGE } },
    }),
  );

export const searchObjectives = async (schoolId: string, q: string, scope: SearchScope, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/curriculum/objectives/search", {
      params: { path: { schoolId }, query: { q, ...scope, cursor, limit: CURRICULUM_PAGE } },
    }),
  );

export const fetchAdoptions = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/adoptions", { params: { path: { schoolId } } }));

export const adoptVersion = async (schoolId: string, versionId: string, adoptedFrom: string | undefined, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/curriculum/adoptions", {
      params: { path: { schoolId } },
      body: { versionId, ...(adoptedFrom ? { adoptedFrom } : {}) },
      headers: withKey(key),
    }),
  );

export const endAdoption = async (schoolId: string, adoptionId: string, adoptedTo?: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/curriculum/adoptions/{adoptionId}/end", {
      params: { path: { schoolId, adoptionId } },
      body: adoptedTo ? { adoptedTo } : {},
    }),
  );

export const fetchSystemChoices = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/education-systems", { params: { path: { schoolId } } }));

export const setSchoolSystem = async (schoolId: string, educationSystemId: string | undefined) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/curriculum/education-system", {
      params: { path: { schoolId } },
      body: educationSystemId ? { educationSystemId } : {},
    }),
  );

export const fetchMappings = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/mappings", { params: { path: { schoolId } } }));

export const mapGradeLevel = async (schoolId: string, gradeLevelId: string, academicLevelId: string | undefined) =>
  ensureOk(
    await api().PUT("/api/v1/schools/{schoolId}/curriculum/mappings/grade-levels/{gradeLevelId}", {
      params: { path: { schoolId, gradeLevelId } },
      body: academicLevelId ? { academicLevelId } : {},
    }),
  );

export const mapSubject = async (schoolId: string, subjectId: string, curriculumSubjectId: string | undefined) =>
  ensureOk(
    await api().PUT("/api/v1/schools/{schoolId}/curriculum/mappings/subjects/{subjectId}", {
      params: { path: { schoolId, subjectId } },
      body: curriculumSubjectId ? { curriculumSubjectId } : {},
    }),
  );

// --- mastery and evidence (children's data) -------------------------------------------------------------------------

export const fetchMastery = async (schoolId: string, studentId: string, subjectId: string | null, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/curriculum/students/{studentId}/mastery", {
      params: { path: { schoolId, studentId }, query: { subjectId: subjectId || undefined, cursor, limit: CURRICULUM_PAGE } },
    }),
  );

export const fetchEvidence = async (schoolId: string, studentId: string, subjectId: string | null, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/curriculum/students/{studentId}/evidence", {
      params: { path: { schoolId, studentId }, query: { subjectId: subjectId || undefined, cursor, limit: CURRICULUM_PAGE } },
    }),
  );

/** A decision about one student on one objective; one `Idempotency-Key` per decision (the same while the same one is retried). */
export const recordMastery = async (
  schoolId: string,
  body: { studentId: string; objectiveId: string; level: MasteryLevel; basisNote?: string },
  key: string,
) => unwrap(await api().POST("/api/v1/schools/{schoolId}/curriculum/mastery", { params: { path: { schoolId } }, body, headers: withKey(key) }));

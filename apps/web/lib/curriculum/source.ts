import {
  ck,
  fetchPlatformLevels,
  fetchPlatformObjectives,
  fetchPlatformSubjects,
  fetchPlatformTopics,
  fetchSchoolLevels,
  fetchSchoolObjectives,
  fetchSchoolSubjects,
  fetchSchoolTopics,
  type TopicScope,
} from "./queries";
import type { Level, Objective, Subject, Topic } from "./types";

/**
 * Where a curriculum tree is read from: the platform editor reads any version (a draft too), a school reads the versions it
 * may browse. The tree component and the objective picker work on this one shape, so they cannot disagree about paging or
 * keys. `scope` is the school id, or "platform"; it is only part of the query key.
 */
export interface Page<T> {
  items: T[];
  nextCursor?: string | null;
}

export interface BrowseSource {
  scope: string;
  levels(versionId: string): Promise<Level[]>;
  subjects(versionId: string): Promise<Subject[]>;
  topics(versionId: string, scope: TopicScope, cursor?: string): Promise<Page<Topic>>;
  objectives(versionId: string, topicId: string, cursor?: string): Promise<Page<Objective>>;
  keys: {
    levels(versionId: string): readonly unknown[];
    subjects(versionId: string): readonly unknown[];
    topics(versionId: string, scope: TopicScope): readonly unknown[];
    objectives(versionId: string, topicId: string): readonly unknown[];
  };
}

export const platformSource: BrowseSource = {
  scope: "platform",
  levels: fetchPlatformLevels,
  subjects: fetchPlatformSubjects,
  topics: fetchPlatformTopics,
  objectives: fetchPlatformObjectives,
  keys: { levels: ck.levels, subjects: ck.subjects, topics: ck.topics, objectives: ck.objectives },
};

export function schoolSource(schoolId: string): BrowseSource {
  return {
    scope: schoolId,
    levels: (versionId) => fetchSchoolLevels(schoolId, versionId),
    subjects: (versionId) => fetchSchoolSubjects(schoolId, versionId),
    topics: (versionId, scope, cursor) => fetchSchoolTopics(schoolId, versionId, scope, cursor),
    objectives: (versionId, topicId, cursor) => fetchSchoolObjectives(schoolId, versionId, topicId, cursor),
    keys: {
      levels: (versionId) => ck.schoolLevels(schoolId, versionId),
      subjects: (versionId) => ck.schoolSubjects(schoolId, versionId),
      topics: (versionId, scope) => ck.schoolTopics(schoolId, versionId, scope),
      objectives: (versionId, topicId) => ck.schoolObjectives(schoolId, versionId, topicId),
    },
  };
}

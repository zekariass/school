/**
 * Routes of the lesson-plan screens. Only ids and the school's slug go into a path (never a title, a text or a comment).
 */
const base = (slug: string) => `/s/${encodeURIComponent(slug)}/lesson-plans`;

export const lessonPlansPath = (slug: string): string => base(slug);

export const lessonPlanPath = (slug: string, planId: string): string => `${base(slug)}/${planId}`;

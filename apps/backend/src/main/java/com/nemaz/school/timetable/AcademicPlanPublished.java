package com.nemaz.school.timetable;

import java.util.UUID;

/**
 * An academic plan that asked to tell the school was published for the first time. Published in that transaction; ids only, never a
 * title or a date of the plan.
 */
public record AcademicPlanPublished(UUID planId, UUID schoolId, UUID publishedBy) {
}

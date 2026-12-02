/**
 * National curriculum and learning standards (Implementation Plan M16, Database_Design 4.21, spec section 127, decisions R-15, D42,
 * D45). <b>M16a is the contract slice</b>: the tables, the tagging port, the objective picker and the permissions, all behind the
 * {@code curriculum} feature, which ships <em>off</em>. M16b adds the platform editor, the CSV import, adoption by a school and
 * mastery.
 * <ul>
 * <li><b>Content</b> ({@code education_systems} > {@code curriculum_versions} > levels, subjects > topics > learning objectives)
 * is global reference data owned by the platform. An education system belongs to a country through data
 * ({@code education_systems.country_code}, null = international); no country is named in code (D42), and nothing is seeded:
 * the national syllabus needs a confirmed source and licence first (an owner item). A version has effective dates and a status
 * (DRAFT, ACTIVE, RETIRED); {@link com.nemaz.school.curriculum.domain.VersionWindow} says when it is in force, on the
 * <em>school's</em> date. A school may use its own {@code schools.education_system_id}, else an international system or one of
 * its country ({@code CurriculumSchools.SYSTEM_AVAILABLE_TO_SCHOOL}, one rule for the picker, tags and evidence).</li>
 * <li><b>Tagging port</b> ({@link com.nemaz.school.curriculum.CurriculumTagging}): other modules tag their objects with
 * objectives. <b>The owning module authorizes</b> through a {@link com.nemaz.school.curriculum.CurriculumTargetPolicy} bean per
 * {@link com.nemaz.school.curriculum.CurriculumTargetType} (the pattern of {@code MediaPurposePolicy}); {@code curriculum}
 * depends on none of them. No bean for a type: tagging and reading tags of that type are refused (fail closed); an unreadable
 * target is 404; a readable one the user may not edit is 403; a tag is never readable without its target. Two policies for one
 * type stop the application from starting. To open a type, the owning module adds its policy bean and calls the port from its
 * own endpoints (tags are not an endpoint of this module). A <em>new</em> tag needs an objective of an ACTIVE version in force
 * today that the target's school may use; tags a target already has survive a later retirement of their version (historical
 * alignment). Tag changes are audited with ids and counts only.</li>
 * <li><b>Objective picker</b> ({@code GET /api/v1/schools/{id}/curriculum/...}): versions, levels, subjects, topics (a tree, keyset
 * paged), objectives of a topic, and a text search. For ACTIVE staff of a school that has the feature on and for holders of
 * {@code school.curriculum.manage}; 404 for somebody who cannot see the school, 403 feature off or not staff. Drafts are never
 * shown to a school. {@code GET /api/v1/platform/curriculum/versions} (permission {@code platform.curriculum.manage}) lists every
 * version with its source, owner and licence.</li>
 * <li><b>Learning evidence</b> ({@link com.nemaz.school.curriculum.LearningEvidence}, write port only): later modules record that a
 * student touched an objective (result, quiz attempt, portfolio item). Evidence is <em>not</em> mastery (only a teacher decides
 * that, M16b) and is never shown to classmates: there is no read endpoint. One row per (student, objective, source), so a
 * listener that runs twice updates it. While a school has the feature off the call writes nothing and returns empty.</li>
 * <li><b>Feature and permissions:</b> feature {@code curriculum} (default off, entitled from SCHOOL_BASIC), permissions
 * {@code platform.curriculum.manage} (platform administrators) and {@code school.curriculum.manage} (platform, country,
 * organization and school administrators).</li>
 * <li><b>Privacy:</b> curriculum text is not personal data, but evidence is children's data: ids, scores and times only, never in
 * logs, events, audit metadata (the audit rows carry ids, the kind of source and counts) or notifications.</li>
 * </ul>
 */
@ApplicationModule(displayName = "Curriculum")
package com.nemaz.school.curriculum;

import org.springframework.modulith.ApplicationModule;

/**
 * National curriculum and learning standards (Implementation Plan M16, Database_Design 4.21, spec section 127, decisions R-15, D42,
 * D45). <b>M16a is the contract slice</b>: the tables, the tagging port, the objective picker and the permissions, all behind the
 * {@code curriculum} feature, which ships <em>off</em>. <b>M16b</b> adds the platform editor, the CSV import, adoption by a school,
 * the mapping of its grades and subjects, mastery and the evidence read side (see the last bullets).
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
 * <li><b>Learning evidence</b> ({@link com.nemaz.school.curriculum.LearningEvidence}, write port): later modules record that a
 * student touched an objective (result, quiz attempt, portfolio item). Evidence is <em>not</em> mastery (only a teacher decides
 * that) and is never shown to classmates (the read side is {@code Mastery}, below). One row per (student, objective, source), so a
 * listener that runs twice updates it. While a school has the feature off the call writes nothing and returns empty.</li>
 * <li><b>Platform editor</b> ({@code CurriculumEditor}, {@code ContentEditor}, {@code /api/v1/platform/curriculum/...},
 * {@code platform.curriculum.manage}, platform administrators only; it needs no school feature because it edits platform reference
 * data). A version is DRAFT (everything editable, invisible to schools), ACTIVE (schools adopt and tag it) or RETIRED (kept for
 * historical alignment). <b>The content of an ACTIVE or RETIRED version is immutable</b> (409
 * {@code curriculum.version_not_editable}): levels, subjects, topics and objectives change only in a DRAFT, and a syllabus changes by
 * cloning a version into a new draft, editing that and activating it, so tags, evidence and mastery always mean what they meant. Of
 * an ACTIVE version only its name, provenance (source, owner, licence) and the end of its effective window can still change. Codes
 * name rows for the import and never change; a topic keeps its subject, level and parent (at most 8 deep). Audit rows carry ids and
 * kinds, never text.</li>
 * <li><b>CSV import</b> ({@code VersionImport}, pure parts in {@code domain.CsvReader} and {@code domain.ImportPlanner}): one file
 * of LEVEL, SUBJECT, TOPIC and OBJECTIVE rows (names by code, any order, a {@code label_<language>} column per language that exists
 * in the {@code languages} table) into a DRAFT version. A dry run reports what a commit would create, update and leave alone; a
 * commit writes everything in one transaction or, when any row has a problem, nothing. Idempotent by code (the same file again
 * changes nothing), never deletes, records the file's SHA-256 and counts (never the file). Nothing is seeded: the files are the
 * platform administrators' own and the national syllabus waits for its source and licence (owner item).</li>
 * <li><b>Adoption and mapping</b> ({@code Adoptions}, {@code /api/v1/schools/{id}/curriculum/adoptions|education-system(s)|mappings},
 * {@code school.curriculum.manage}, feature on): a school adopts only an ACTIVE version of an education system available to it
 * (periods never overlap for one version; ending keeps the history) and maps its grades and subjects only to levels and subjects of
 * a version it follows today. Mappings survive the end of an adoption.</li>
 * <li><b>Mastery</b> ({@code Mastery}, {@code /api/v1/schools/{id}/curriculum/mastery} and {@code .../students/{id}/mastery|evidence}):
 * <b>written only by a teacher</b> of the student for that subject (an ACTIVE LEAD, CO_TEACHER or the SUBJECT_TEACHER of it, never an
 * assistant or an administrator, for a school subject mapped to the objective's subject); a decision is a new row, the newest is
 * the current level; nothing is automatic. <b>Read only by</b> the student, the ACTIVE teachers of their classes and their
 * guardians ({@code GuardianAccess}, {@code view_academics}); everybody else, classmates and administrators included, gets the same
 * 404 as for an unknown student. The teacher's note and who decided are staff-only; reads by others than the student are audited.
 * <b>The guardian's switch</b> ({@code .../students/{id}/progress-availability}, {@code Mastery.progressAvailability}): a guardian
 * (ACTIVE, unrestricted link with {@code view_academics}, read per request) of an ACTIVE student of the school gets
 * {@code {progressAvailable}}, true while the school has the feature on; everybody else gets the 404 of an unknown student. It reads
 * no level and is not audited; it exists so that the clients do not probe a child's levels to decide whether to show a link.
 * <b>Where a teacher may record</b> (U-69, {@code canRecordMastery} and {@code masteryScopes} of {@code GET .../curriculum/capabilities},
 * {@code Mastery.masteryScopes}): per ACTIVE class the school subjects the caller may decide for, built from the same SQL fragments
 * as the write rule ({@code TEACHER_FROM}, {@code WRITER_RULE}, {@code SUBJECT_RULE}) so that the two cannot disagree; the clients
 * offer "record a level" only for a class listed there (the student's membership and the subject mapping are still checked per
 * record). Change the write rule only through those fragments.</li>
 * <li><b>Governance</b>: {@code CurriculumDataSubject} (export of the student's own evidence and mastery without the note; erasure)
 * and {@code CurriculumRetention} (categories {@code LEARNING_EVIDENCE} and {@code MASTERY_RECORDS}, placeholder 1825 days).</li>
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

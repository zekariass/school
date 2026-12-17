/**
 * Assessment and grading (Implementation Plan M18a, Database_Design §4.22, spec §25 and §26, Spec_Review R-15 and D42), shipped switched
 * off (feature {@code grading}). This slice is the offline half: grading schemes and bands, rubrics, assessments, results, the
 * gradebook and publication to families. The evidence feed (M16) is wired, an assignment may count in the gradebook (see the README); the
 * quiz engine is M18b and assessment plans, marklists, period results, ranking and amendments are M40 (both described in the README), built on
 * these tables.
 * <ul>
 * <li><b>Schemes:</b> country templates are data (a repeatable seed keyed by the country code; nothing here names a country) and a
 * school copies one or writes its own; a mark is scaled to the scheme's scale and belongs to the band with the highest minimum at or
 * below it. The label is stored with the result, so a later change of the scheme never rewrites what a family was told.</li>
 * <li><b>Who grades:</b> the ACTIVE LEAD and CO_TEACHER of a class (all its subjects), a SUBJECT_TEACHER (their subject only),
 * holders of {@code school.grading.manage} (any class) and, to read only, {@code school.grading.read}. An assistant, a student, a
 * guardian and a class manager without those cannot. Unpublished marks are visible to these people only.</li>
 * <li><b>Publication:</b> results are DRAFT until a teacher publishes the assessment; then the child and ACTIVE, unrestricted
 * guardians with {@code can_view_academics} read them (never a classmate's, an average or a rank). A published assessment cannot be
 * changed (amendments are M40); a manager can take it back with a reason code.</li>
 * <li><b>Period grades</b> are computed from the weights of the assessments of a subject and period, never by deltas, and the teacher
 * may override the score with a reason code.</li>
 * <li><b>Objectives and evidence:</b> assessments are tagged through {@code curriculum.CurriculumTagging} ({@code AssessmentTargetPolicy} applies the
 * gradebook's own rule); publishing feeds one piece of learning evidence per mark and objective through {@code curriculum.LearningEvidence}
 * (evidence is not mastery).</li>
 * <li><b>Quizzes (M18b):</b> a quiz of a class with its questions, a student's attempts and their answers, graded by machine and by hand
 * and carried into the gradebook by the teacher. <b>Answer secrecy:</b> a student or guardian receives only {@code QuizPaperModels}
 * records (no key, no explanation, no verdict) built by queries that select no key column, except the released review, which needs the
 * quiz released after it closed, the marks published and a graded attempt. The server's clock decides every deadline.</li>
 * <li><b>Children's data:</b> marks, feedback, comments and names never appear in logs, events, audit metadata or notifications.</li>
 * </ul>
 * Other modules use the event {@link com.nemaz.school.grading.GradesPublished}, which carries ids only.
 */
@ApplicationModule(displayName = "Grading")
package com.nemaz.school.grading;

import org.springframework.modulith.ApplicationModule;

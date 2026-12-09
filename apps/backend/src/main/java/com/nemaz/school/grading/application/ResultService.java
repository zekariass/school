package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.grading.GradesPublished;
import com.nemaz.school.grading.application.AssessmentService.Row;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.GradingModels.AssessmentView;
import com.nemaz.school.grading.application.GradingModels.ResultEntry;
import com.nemaz.school.grading.application.GradingModels.ResultOutcome;
import com.nemaz.school.grading.application.GradingModels.ResultView;
import com.nemaz.school.grading.application.GradingModels.ResultsRequest;
import com.nemaz.school.grading.application.GradingModels.ResultsWritten;
import com.nemaz.school.grading.application.GradingModels.RubricScoreEntry;
import com.nemaz.school.grading.application.GradingModels.UnpublishRequest;
import com.nemaz.school.grading.application.GradingModels.WriteOutcome;
import com.nemaz.school.grading.application.GradingScales.Band;
import com.nemaz.school.grading.application.GradingScales.Scale;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Entering, publishing and taking back the results of an assessment (Database_Design §4.22). Callers are the people who grade the
 * assessment's subject ({@link GradingAccess}); the assessment row is locked for the whole request, so two editors, a publication
 * and a deletion are serialized.
 * <ul>
 * <li><b>Bulk write:</b> up to 200 entries, each the full state of one student's mark (score, absent, excused, or none, plus the rubric
 * levels) and optionally feedback. Each entry is answered on its own: SAVED, UNCHANGED (the same content, so a retry is harmless),
 * CONFLICT (the stored result is newer than {@code expectedVersion}: nothing is overwritten) or REJECTED (a code). Only ACTIVE
 * students of the class get results. The band and label are computed when the mark is written and stored with it.</li>
 * <li><b>Publication:</b> the marks of the assessment (not the blank rows) become PUBLISHED together with the assessment; a
 * published assessment cannot change (409 {@code grading.assessment_published}). Only a grading manager takes it back, with a
 * reason code; that also takes back the published period grades of the subject and period, which were computed from it.</li>
 * <li>No mark, comment or name goes into the audit entry, the event or a log: they carry ids, counts and codes.</li>
 * </ul>
 */
@Service
@Transactional
public class ResultService {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final GradingAccess access;

	private final AssessmentService assessments;

	private final RubricService rubrics;

	private final GradingScales scales;

	private final ResultQueries queries;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private final CurriculumTagging tagging;

	private final PlanQueries plans;
	private final PeriodResultService periodResults;

	ResultService(JdbcClient jdbc, AuditLog audit, GradingAccess access, AssessmentService assessments, RubricService rubrics,
			GradingScales scales, ResultQueries queries, ApplicationEventPublisher events, Clock clock, CurriculumTagging tagging, PlanQueries plans,
			PeriodResultService periodResults) {
		this.plans = plans;
		this.periodResults = periodResults;
		this.jdbc = jdbc;
		this.audit = audit;
		this.access = access;
		this.assessments = assessments;
		this.rubrics = rubrics;
		this.scales = scales;
		this.queries = queries;
		this.events = events;
		this.clock = clock;
		this.tagging = tagging;
	}

	/** A stored result as the rules compare it. */
	private record Existing(UUID id, int version, BigDecimal score, boolean absent, boolean excused, String feedback,
			Map<UUID, UUID> levels, Map<UUID, String> comments) {
	}

	/** An entry after checking: what the result should be, or why not. */
	private record Evaluation(String error, BigDecimal score, boolean absent, boolean excused, Map<UUID, BigDecimal> points,
			Map<UUID, UUID> levels, Map<UUID, String> comments) {

		static Evaluation rejected(String code) {
			return new Evaluation(code, null, false, false, Map.of(), Map.of(), Map.of());
		}

	}

	public ResultsWritten write(CurrentUser user, UUID schoolId, UUID classId, UUID assessmentId, ResultsRequest request) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		Row row = this.assessments.loadWritable(rights, assessmentId, true);
		requireGradable(row);
		if (row.componentId() != null) {
			this.assessments.requireMarksOpen(assessmentId);
		}
		Set<UUID> requested = new HashSet<>();
		for (ResultEntry e : request.entries()) {
			if (!requested.add(e.studentId())) {
				throw ApiException.badRequest("grading.duplicate_entry");
			}
		}
		Applied applied = apply(user.userId(), row, request.entries(), requested, false);
		Map<UUID, ResultView> current = new LinkedHashMap<>();
		if (!applied.changed().isEmpty()) {
			for (ResultView v : this.queries.results(List.of(assessmentId), applied.changed())) {
				current.put(v.studentId(), v);
			}
		}
		List<ResultOutcome> withResults = new ArrayList<>();
		for (ResultOutcome o : applied.outcomes()) {
			boolean carries = o.outcome() == WriteOutcome.SAVED || o.outcome() == WriteOutcome.CONFLICT || o.outcome() == WriteOutcome.UNCHANGED;
			withResults.add(carries ? new ResultOutcome(o.studentId(), o.outcome(), o.code(), current.get(o.studentId())) : o);
		}
		return new ResultsWritten(withResults, applied.saved(), applied.unchanged(), applied.conflicts(), applied.rejected(),
				this.assessments.view(this.assessments.load(schoolId, classId, assessmentId, false)));
	}

	/** What {@link #apply} did. */
	record Applied(List<ResultOutcome> outcomes, Set<UUID> changed, int saved, int unchanged, int conflicts, int rejected) {
	}

	/**
	 * The one write of marks. The caller has authorized the actor, locked the assessment and checked that its marks are open
	 * ({@link #requireGradable}, the marklist); the gradebook's bulk write and the marks of a linked assignment both end here.
	 */
	Applied apply(UUID actorId, Row row, List<ResultEntry> entries, Set<UUID> requested, boolean fromAssignment) {
		UUID assessmentId = row.id();
		UUID schoolId = row.schoolId();
		UUID classId = row.classId();
		Set<UUID> inClass = new HashSet<>(this.jdbc.sql("""
				select student_id from class_students where class_id = :class and status = 'ACTIVE' and student_id in (:students)""")
			.param("class", classId)
			.param("students", requested)
			.query(UUID.class)
			.list());
		Map<UUID, Existing> existing = existing(assessmentId, requested);
		RubricService.Structure rubric = (row.rubricId() != null) ? this.rubrics.structureOf(row.rubricId()) : null;
		Scale scale = this.scales.forAssessment(schoolId, row.schemeId()).orElse(null);
		Instant now = this.clock.instant();
		List<ResultOutcome> outcomes = new ArrayList<>();
		Set<UUID> changed = new HashSet<>();
		int saved = 0;
		int unchanged = 0;
		int conflicts = 0;
		int rejected = 0;
		for (ResultEntry e : entries) {
			if (!inClass.contains(e.studentId())) {
				outcomes.add(new ResultOutcome(e.studentId(), WriteOutcome.REJECTED, "grading.student_not_in_class", null));
				rejected++;
				continue;
			}
			Evaluation ev = evaluate(e, row, rubric);
			if (ev.error() != null) {
				outcomes.add(new ResultOutcome(e.studentId(), WriteOutcome.REJECTED, ev.error(), null));
				rejected++;
				continue;
			}
			Existing old = existing.get(e.studentId());
			String feedback = (e.feedback() == null) ? ((old != null) ? old.feedback() : null) : blankToNull(PlainText.clean(e.feedback()));
			boolean blank = ev.score() == null && !ev.absent() && !ev.excused() && feedback == null && ev.levels().isEmpty();
			if (old == null && blank) {
				outcomes.add(new ResultOutcome(e.studentId(), WriteOutcome.UNCHANGED, null, null));
				unchanged++;
				continue;
			}
			if (old != null && same(old, ev, feedback)) {
				outcomes.add(new ResultOutcome(e.studentId(), WriteOutcome.UNCHANGED, null, null));
				unchanged++;
				changed.add(e.studentId());
				continue;
			}
			if (old != null && (e.expectedVersion() == null || e.expectedVersion() != old.version())) {
				outcomes.add(new ResultOutcome(e.studentId(), WriteOutcome.CONFLICT, "grading.result_changed", null));
				conflicts++;
				changed.add(e.studentId());
				continue;
			}
			Band band = (scale != null && ev.score() != null) ? scale.forScore(ev.score(), row.maxScore()).orElse(null) : null;
			UUID id = (old != null) ? old.id() : Ids.newId();
			if (old == null) {
				this.jdbc.sql("""
						insert into assessment_results (id, assessment_id, student_id, school_id, score, grade_band_id, grade_label, is_absent,
						                                is_excused, feedback, status, graded_by, graded_at)
						values (:id, :assessment, :student, :school, :score, :band, :label, :absent, :excused, :feedback, 'DRAFT', :by, :at)""")
					.param("id", id)
					.param("assessment", assessmentId)
					.param("student", e.studentId())
					.param("school", schoolId)
					.param("score", ev.score())
					.param("band", (band != null) ? band.id() : null)
					.param("label", (band != null) ? band.label() : null)
					.param("absent", ev.absent())
					.param("excused", ev.excused())
					.param("feedback", feedback)
					.param("by", actorId)
					.param("at", java.sql.Timestamp.from(now))
					.update();
			}
			else {
				int updated = this.jdbc.sql("""
						update assessment_results set score = :score, grade_band_id = :band, grade_label = :label, is_absent = :absent,
						       is_excused = :excused, feedback = :feedback, graded_by = :by, graded_at = :at, updated_at = now(), version = version + 1
						where id = :id and version = :version and status = 'DRAFT'""")
					.param("id", id)
					.param("version", old.version())
					.param("score", ev.score())
					.param("band", (band != null) ? band.id() : null)
					.param("label", (band != null) ? band.label() : null)
					.param("absent", ev.absent())
					.param("excused", ev.excused())
					.param("feedback", feedback)
					.param("by", actorId)
					.param("at", java.sql.Timestamp.from(now))
					.update();
				if (updated == 0) {
					// the stored result moved on (or left DRAFT) since it was read: nothing is overwritten, the writer sees the current one
					outcomes.add(new ResultOutcome(e.studentId(), WriteOutcome.CONFLICT, "grading.result_changed", null));
					conflicts++;
					changed.add(e.studentId());
					continue;
				}
			}
			if (rubric != null) {
				this.jdbc.sql("delete from assessment_result_rubric_scores where result_id = :id").param("id", id).update();
				for (Map.Entry<UUID, UUID> level : ev.levels().entrySet()) {
					this.jdbc.sql("""
							insert into assessment_result_rubric_scores (result_id, criterion_id, level_id, points, comment)
							values (:result, :criterion, :level, :points, :comment)""")
						.param("result", id)
						.param("criterion", level.getKey())
						.param("level", level.getValue())
						.param("points", ev.points().get(level.getKey()))
						.param("comment", ev.comments().get(level.getKey()))
						.update();
				}
			}
			outcomes.add(new ResultOutcome(e.studentId(), WriteOutcome.SAVED, null, null));
			saved++;
			changed.add(e.studentId());
		}
		if (saved > 0 && row.componentId() != null) {
			lockPlan(schoolId, assessmentId, now);
		}
		if (saved > 0 && row.status() == AssessmentStatus.DRAFT) {
			this.jdbc.sql("update assessments set status = 'GRADING', updated_at = now(), version = version + 1 where id = :id")
				.param("id", assessmentId)
				.update();
		}
		else if (saved > 0) {
			this.jdbc.sql("update assessments set updated_at = now() where id = :id").param("id", assessmentId).update();
		}
		this.audit.record(AuditEntry.of("grading.results.write", AuditOutcome.SUCCESS)
			.actor(actorId)
			.target("assessment", assessmentId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("saved", saved)
			.metadata("unchanged", unchanged)
			.metadata("conflicts", conflicts)
			.metadata("rejected", rejected)
			.metadata("fromAssignment", fromAssignment));
		return new Applied(outcomes, changed, saved, unchanged, conflicts, rejected);
	}

	/** Publishes the marks of the assessment to the child and the child's guardians. */
	public AssessmentView publish(CurrentUser user, UUID schoolId, UUID classId, UUID assessmentId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		Row row = this.assessments.loadWritable(rights, assessmentId, true);
		requireGradable(row);
		if (row.componentId() != null) {
			// an assessment of a plan is published with its marklist, never alone (M40)
			throw ApiException.conflict("grading.marklist_required");
		}
		int marks = this.jdbc.sql("""
				select count(*) from assessment_results where assessment_id = :id and (score is not null or is_absent or is_excused)""")
			.param("id", assessmentId)
			.query(Integer.class)
			.single();
		if (marks == 0) {
			throw ApiException.conflict("grading.nothing_to_publish");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update assessment_results set status = 'PUBLISHED', updated_at = now(), version = version + 1
				where assessment_id = :id and (score is not null or is_absent or is_excused)""")
			.param("id", assessmentId)
			.update();
		this.jdbc.sql("""
				update assessments set status = 'PUBLISHED', results_published_at = :at, updated_at = now(), version = version + 1 where id = :id""")
			.param("at", java.sql.Timestamp.from(now))
			.param("id", assessmentId)
			.update();
		List<UUID> objectives = this.tagging.tagsOf(user, CurriculumTargetType.ASSESSMENT, assessmentId).stream().map((t) -> t.objective().id()).toList();
		this.events.publishEvent(new GradesPublished(Ids.newId(), schoolId, classId, GradesPublished.Kind.ASSESSMENT, assessmentId, row.subjectId(),
				row.periodId(), objectives, now));
		this.audit.record(AuditEntry.of("grading.assessment.publish", AuditOutcome.SUCCESS)
			.target("assessment", assessmentId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("results", marks));
		return this.assessments.view(this.assessments.load(schoolId, classId, assessmentId, false));
	}

	/** A grading manager takes published results back (they stop being visible to families). Period grades built on them go back too. */
	public AssessmentView unpublish(CurrentUser user, UUID schoolId, UUID classId, UUID assessmentId, UnpublishRequest request) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (!rights.manage()) {
			throw ApiException.forbidden("grading.not_allowed");
		}
		Row row = this.assessments.loadReadable(rights, assessmentId, true);
		if (row.status() != AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_not_published");
		}
		if (row.componentId() != null) {
			throw ApiException.conflict("grading.marklist_required");
		}
		this.jdbc.sql("update assessment_results set status = 'DRAFT', updated_at = now(), version = version + 1 where assessment_id = :id and status = 'PUBLISHED'")
			.param("id", assessmentId)
			.update();
		this.jdbc.sql("update assessments set status = 'GRADING', results_published_at = null, updated_at = now(), version = version + 1 where id = :id")
			.param("id", assessmentId)
			.update();
		int periodGrades = 0;
		// a group with a counting plan has its period lines released and taken back only with its marklist (M40): this assessment is not
		// part of them, so the lines, the marklist and the results stay as they are
		if (row.subjectId() != null && row.periodId() != null
				&& !hasCountingPlan(classId, row.subjectId(), row.periodId())) {
			periodGrades = this.jdbc.sql("""
					update period_grades set status = 'DRAFT', published_at = null, updated_at = now(), version = version + 1
					where class_id = :class and subject_id = :subject and academic_period_id = :period and status = 'PUBLISHED'""")
				.param("class", classId)
				.param("subject", row.subjectId())
				.param("period", row.periodId())
				.update();
			if (periodGrades > 0) {
				this.periodResults.recomputeIfAny(schoolId, classId, row.periodId());
			}
		}
		this.audit.record(AuditEntry.of("grading.assessment.unpublish", AuditOutcome.SUCCESS)
			.target("assessment", assessmentId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("reason", request.reasonCode().name())
			.metadata("periodGrades", periodGrades));
		return this.assessments.view(this.assessments.load(schoolId, classId, assessmentId, false));
	}

	// --- internals ----------------------------------------------------------------------------------------

	/** Whether a plan computes the period grades of the group; taken under the group's lock, as the marklist and period workflows do. */
	private boolean hasCountingPlan(UUID classId, UUID subjectId, UUID periodId) {
		AdvisoryLocks.acquire(this.jdbc, "grading.period:" + classId + ":" + subjectId + ":" + periodId);
		return this.plans.countingPlan(classId, subjectId, periodId).isPresent();
	}

	/** The first result of an assessment of an ACTIVE plan locks the plan: from now on a change needs a reason (M40). */
	private void lockPlan(UUID schoolId, UUID assessmentId, Instant now) {
		this.plans.linkOf(assessmentId).filter((l) -> l.planStatus() == MarklistModels.PlanStatus.ACTIVE).ifPresent((l) -> {
			int locked = this.jdbc.sql("update assessment_plans set status = 'LOCKED', locked_at = :at, updated_at = now(), version = version + 1 where id = :id and status = 'ACTIVE'")
				.param("at", java.sql.Timestamp.from(now))
				.param("id", l.planId())
				.update();
			if (locked > 0) {
				this.audit.record(AuditEntry.of("grading.plan.lock", AuditOutcome.SUCCESS).target("assessment_plan", l.planId()).school(schoolId));
			}
		});
	}

	static void requireGradable(Row row) {
		if (row.status() == AssessmentStatus.PUBLISHED) {
			throw ApiException.conflict("grading.assessment_published");
		}
		if (row.status() == AssessmentStatus.OPEN || row.maxScore() == null) {
			throw ApiException.conflict("grading.assessment_not_gradable");
		}
	}

	private Map<UUID, Existing> existing(UUID assessmentId, Set<UUID> students) {
		Map<UUID, Existing> out = new HashMap<>();
		Map<UUID, UUID> byResult = new HashMap<>();
		this.jdbc.sql("""
				select id, student_id, version, score, is_absent, is_excused, feedback from assessment_results
				where assessment_id = :id and student_id in (:students)""")
			.param("id", assessmentId)
			.param("students", students)
			.query((rs, i) -> {
				UUID id = Rows.uuid(rs, "id");
				UUID student = Rows.uuid(rs, "student_id");
				byResult.put(id, student);
				out.put(student, new Existing(id, rs.getInt("version"), rs.getBigDecimal("score"), rs.getBoolean("is_absent"),
						rs.getBoolean("is_excused"), rs.getString("feedback"), new LinkedHashMap<>(), new LinkedHashMap<>()));
				return 0;
			})
			.list();
		if (!byResult.isEmpty()) {
			this.jdbc.sql("select result_id, criterion_id, level_id, comment from assessment_result_rubric_scores where result_id in (:ids)")
				.param("ids", byResult.keySet())
				.query((rs, i) -> {
					Existing e = out.get(byResult.get(Rows.uuid(rs, "result_id")));
					e.levels().put(Rows.uuid(rs, "criterion_id"), Rows.uuid(rs, "level_id"));
					if (rs.getString("comment") != null) {
						e.comments().put(Rows.uuid(rs, "criterion_id"), rs.getString("comment"));
					}
					return 0;
				})
				.list();
		}
		return out;
	}

	private static boolean same(Existing old, Evaluation ev, String feedback) {
		boolean score = (old.score() == null) ? ev.score() == null : (ev.score() != null && old.score().compareTo(ev.score()) == 0);
		return score && old.absent() == ev.absent() && old.excused() == ev.excused() && Objects.equals(old.feedback(), feedback)
				&& old.levels().equals(ev.levels()) && old.comments().equals(ev.comments());
	}

	private static String blankToNull(String text) {
		return text.isEmpty() ? null : text;
	}

	/** What one entry means for this assessment, or the code of why it cannot be saved. */
	private static Evaluation evaluate(ResultEntry e, Row a, RubricService.Structure rubric) {
		boolean absent = Boolean.TRUE.equals(e.absent());
		boolean excused = Boolean.TRUE.equals(e.excused());
		List<RubricScoreEntry> chosen = (e.rubricScores() != null) ? e.rubricScores() : List.of();
		if (absent && excused) {
			return Evaluation.rejected("grading.result_invalid");
		}
		if (absent || excused) {
			if (e.score() != null || !chosen.isEmpty()) {
				return Evaluation.rejected("grading.result_invalid");
			}
			return new Evaluation(null, null, absent, excused, Map.of(), Map.of(), Map.of());
		}
		if (rubric == null) {
			if (!chosen.isEmpty()) {
				return Evaluation.rejected("grading.result_invalid");
			}
			BigDecimal score = e.score();
			if (score == null) {
				return new Evaluation(null, null, false, false, Map.of(), Map.of(), Map.of());
			}
			if (score.stripTrailingZeros().scale() > 2) {
				return Evaluation.rejected("grading.score_invalid");
			}
			if (score.signum() < 0 || score.compareTo(a.maxScore()) > 0) {
				return Evaluation.rejected("grading.score_out_of_range");
			}
			return new Evaluation(null, score.setScale(2, RoundingMode.UNNECESSARY), false, false, Map.of(), Map.of(), Map.of());
		}
		if (e.score() != null) {
			return Evaluation.rejected("grading.result_invalid");
		}
		if (chosen.isEmpty()) {
			return new Evaluation(null, null, false, false, Map.of(), Map.of(), Map.of());
		}
		Map<UUID, UUID> levels = new LinkedHashMap<>();
		Map<UUID, BigDecimal> points = new LinkedHashMap<>();
		Map<UUID, String> comments = new LinkedHashMap<>();
		BigDecimal total = BigDecimal.ZERO;
		for (RubricScoreEntry s : chosen) {
			BigDecimal levelPoints = rubric.pointsByCriterionAndLevel().getOrDefault(s.criterionId(), Map.of()).get(s.levelId());
			if (levelPoints == null || levels.containsKey(s.criterionId())) {
				return Evaluation.rejected("grading.rubric_score_invalid");
			}
			levels.put(s.criterionId(), s.levelId());
			points.put(s.criterionId(), levelPoints);
			String comment = (s.comment() != null) ? PlainText.clean(s.comment()) : "";
			if (!comment.isEmpty()) {
				comments.put(s.criterionId(), comment);
			}
			total = total.add(levelPoints.multiply(rubric.weights().get(s.criterionId())));
		}
		if (levels.size() != rubric.weights().size()) {
			return Evaluation.rejected("grading.rubric_score_invalid");
		}
		return new Evaluation(null, total.setScale(2, RoundingMode.HALF_UP), false, false, points, levels, comments);
	}

}

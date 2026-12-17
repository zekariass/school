package com.nemaz.school.grading.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.ExamFamilyModels.FamilyExamAttempt;
import com.nemaz.school.grading.application.ExamFamilyModels.FamilyExamCard;
import com.nemaz.school.grading.application.ExamPaperModels.ExamState;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A guardian's view of a child's online exams (M42 follow-up): the upcoming, open and past exams of the child's classes with their
 * title, time, state and whether the child sat them, and whether the marks and the review are open in the quiz engine. Only a guardian
 * (the student has {@code GET /exams}): {@link GradingAccess#familyStudent} (an ACTIVE link that is not custody-restricted and allows
 * academics, read on every request, the child ACTIVE or TRANSFERRED in the school), then the school's {@code exams} feature.
 * Everything is read in SQL that selects no question, key, code, network, device, signal or allowance column; a past exam of a class
 * the child has left is still listed, an upcoming or open one only while the child is ACTIVE in the class. Same-class children and
 * other classes' exams never appear.
 */
@Service
@Transactional(readOnly = true)
public class ExamFamilyViews {

	private static final int PAGE = 50;

	private final JdbcClient jdbc;

	private final GradingAccess access;

	private final ExamAccess exams;

	private final Clock clock;

	ExamFamilyViews(JdbcClient jdbc, GradingAccess access, ExamAccess exams, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.exams = exams;
		this.clock = clock;
	}

	public CursorPage<FamilyExamCard> cards(CurrentUser user, UUID schoolId, UUID studentId, String cursor, Integer limit) {
		UUID child = this.access.familyStudent(user, schoolId, studentId);
		if (child.equals(user.userId())) {
			// the student reads their own exams at GET /exams: this list is the guardian's
			throw ApiException.notFound("grading.student_not_found");
		}
		this.exams.requireEnabled(schoolId);
		int size = Math.min(Cursors.clampLimit(limit), PAGE);
		Instant now = this.clock.instant();
		StringBuilder sql = new StringBuilder("""
				select es.id, es.quiz_id, es.class_id, es.opens_at, es.closes_at, es.duration_s, q.title, q.closed_at, q.answers_release, q.answers_released_at,
				       a.subject_id, s.name as subject_name, a.status as assessment_status, coalesce(c.timezone, sc.timezone) as zone,
				       t.status as attempt_status
				from exam_sittings es join quizzes q on q.id = es.quiz_id join assessments a on a.id = es.assessment_id
				join schools sc on sc.id = es.school_id join classes cl on cl.id = es.class_id
				left join campuses c on c.id = cl.campus_id and c.school_id = es.school_id left join subjects s on s.id = a.subject_id
				left join quiz_attempts t on t.quiz_id = es.quiz_id and t.student_id = :child
				where es.school_id = :school and es.status = 'SCHEDULED' and q.status = 'PUBLISHED'
				  and exists (select 1 from class_students cs where cs.class_id = es.class_id and cs.student_id = :child
				              and (cs.status = 'ACTIVE' or q.closed_at is not null or es.closes_at <= :now))""");
		Map<String, Object> params = new HashMap<>();
		params.put("school", schoolId);
		params.put("child", child);
		params.put("now", Timestamp.from(now));
		if (cursor != null) {
			sql.append(" and es.id < :after");
			try {
				params.put("after", UUID.fromString(Cursors.decode(cursor, 1).getFirst()));
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		sql.append(" order by es.id desc limit :n");
		params.put("n", size + 1);
		List<FamilyExamCard> out = this.jdbc.sql(sql.toString()).params(params).query((rs, i) -> {
			Instant opens = Rows.instant(rs, "opens_at");
			Instant closes = Rows.instant(rs, "closes_at");
			boolean closedEarly = rs.getTimestamp("closed_at") != null;
			boolean over = closedEarly || !now.isBefore(closes);
			ExamState state = over ? ExamState.CLOSED : now.isBefore(opens) ? ExamState.SCHEDULED : ExamState.OPEN;
			String attemptStatus = rs.getString("attempt_status");
			boolean handedIn = attemptStatus != null && (!attemptStatus.equals("IN_PROGRESS") || over);
			FamilyExamAttempt attempt = (attemptStatus == null) ? FamilyExamAttempt.NOT_STARTED : handedIn ? FamilyExamAttempt.HANDED_IN : FamilyExamAttempt.STARTED;
			boolean published = "PUBLISHED".equals(rs.getString("assessment_status"));
			String release = rs.getString("answers_release");
			boolean released = over && !"NEVER".equals(release) && (rs.getTimestamp("answers_released_at") != null || "AT_CLOSE".equals(release));
			int minutes = (int) ((rs.getInt("duration_s") + 59L) / 60);
			return new FamilyExamCard(Rows.uuid(rs, "id"), Rows.uuid(rs, "quiz_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"),
					rs.getString("subject_name"), rs.getString("title"), state, opens, closes, minutes, attempt, published,
					published && released && attempt == FamilyExamAttempt.HANDED_IN, rs.getString("zone"), now);
		}).list();
		return CursorPage.fromOverfetch(out, size, (c) -> Cursors.encode(c.sittingId().toString()));
	}

}

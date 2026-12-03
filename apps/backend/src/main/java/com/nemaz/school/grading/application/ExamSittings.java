package com.nemaz.school.grading.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.application.ExamModels.ResultsRelease;
import com.nemaz.school.grading.application.ExamModels.SignalType;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Rows of the exam tables as the staff and student services need them (M42): the sitting, the accommodation of one student, the
 * digests of access codes and device keys, and the append of integrity signals. Nothing here reads a question.
 */
@Component
class ExamSittings {

	/** Most signals kept per attempt: further ones are dropped, so a looping client cannot fill the table. */
	static final int MAX_SIGNALS = 500;

	record Sitting(UUID id, UUID schoolId, UUID classId, UUID assessmentId, UUID quizId, Instant opensAt, Instant closesAt, int durationSeconds,
			int graceSeconds, String accessCodeHash, List<String> networks, boolean singleDevice, boolean shuffleQuestions, boolean shuffleOptions,
			ResultsRelease resultsRelease, int questionsPerPage, int version) {

		/** The seconds a student with this extra time has from their start. */
		long secondsWith(int extraTimePct) {
			return (long) this.durationSeconds * (100 + extraTimePct) / 100;
		}

		/** The server's deadline of an attempt started at {@code start}: the student's own time, never past the closing time. */
		Instant deadline(Instant start, int extraTimePct) {
			Instant own = start.plusSeconds(secondsWith(extraTimePct));
			return own.isBefore(this.closesAt) ? own : this.closesAt;
		}

	}

	static final String COLUMNS = """
			es.id, es.school_id, es.class_id, es.assessment_id, es.quiz_id, es.opens_at, es.closes_at, es.duration_s, es.grace_s, es.access_code_hash,
			array_to_string(es.ip_allowlist, ',') as networks, es.single_device, es.shuffle_questions, es.shuffle_options, es.results_release,
			es.questions_per_page, es.version""";

	private final JdbcClient jdbc;

	ExamSittings(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	static Sitting sitting(ResultSet rs, int i) throws SQLException {
		String networks = rs.getString("networks");
		return new Sitting(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "assessment_id"), Rows.uuid(rs, "quiz_id"),
				Rows.instant(rs, "opens_at"), Rows.instant(rs, "closes_at"), rs.getInt("duration_s"), rs.getInt("grace_s"), rs.getString("access_code_hash"),
				(networks == null || networks.isEmpty()) ? List.of() : List.of(networks.split(",")), rs.getBoolean("single_device"),
				rs.getBoolean("shuffle_questions"), rs.getBoolean("shuffle_options"), ResultsRelease.valueOf(rs.getString("results_release")),
				rs.getInt("questions_per_page"), rs.getInt("version"));
	}

	/** The scheduled (not cancelled) sitting of a quiz. */
	Optional<Sitting> ofQuiz(UUID quizId, boolean lock) {
		return this.jdbc.sql("select " + COLUMNS + " from exam_sittings es where es.quiz_id = :quiz and es.status = 'SCHEDULED'" + (lock ? " for update" : ""))
			.param("quiz", quizId)
			.query(ExamSittings::sitting)
			.optional();
	}

	int extraTime(UUID sittingId, UUID studentId) {
		return this.jdbc.sql("select extra_time_pct from exam_accommodations where exam_sitting_id = :sitting and student_id = :student")
			.param("sitting", sittingId)
			.param("student", studentId)
			.query(Integer.class)
			.optional()
			.orElse(0);
	}

	/** Appends a signal with the server's time; beyond {@link #MAX_SIGNALS} per attempt it is dropped. */
	void signal(UUID attemptId, UUID schoolId, SignalType type, Instant now, Instant clientTime) {
		this.jdbc.sql("""
				insert into quiz_attempt_events (attempt_id, school_id, event_type, occurred_at, client_ts)
				select :attempt, :school, :type, :now, cast(:client as timestamptz)
				where (select count(*) from quiz_attempt_events where attempt_id = :attempt) < :max""")
			.param("attempt", attemptId)
			.param("school", schoolId)
			.param("type", type.name())
			.param("now", Timestamp.from(now))
			.param("client", (clientTime == null) ? null : Timestamp.from(clientTime))
			.param("max", MAX_SIGNALS)
			.update();
	}

	/** The digest of an access code or a device key, bound to its sitting; the value itself is never stored. */
	static String digest(UUID sittingId, String value) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest((sittingId + "\n" + value).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(hash);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}

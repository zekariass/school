package com.nemaz.school.tutoring.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tutoring.application.ReviewModels.AuthorRole;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The rows of {@code tutor_reviews} (M50). Nothing here decides who may act: the services do, before they call it. */
@Component
class ReviewStore {

	private static final TypeReference<Map<String, String>> LABELS = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final JsonMapper json;

	ReviewStore(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** The words are the author's and the tutor's own: never in a log. */
	record Row(UUID id, UUID tutorId, UUID authorId, UUID bookingId, UUID enrolmentId, String countryCode, int rating, String body, AuthorRole authorRole,
			String ageBand, Map<String, String> grade, String subject, ReviewStatus status, Instant sourceCompletedAt, Instant editedAt,
			String replyBody, Instant repliedAt, UUID moderationCaseId, Instant moderationHiddenAt, Instant createdAt) {

		@Override
		public String toString() {
			return "Row[id=" + this.id + ", status=" + this.status + ", text=redacted]";
		}

	}

	static final String COLUMNS = """
			r.id, r.tutor_id, r.author_id, r.booking_id, r.enrolment_id, r.country_code, r.rating, r.body, r.author_role, r.age_band,
			r.grade::text as grade_json, r.subject_label, r.status, r.source_completed_at, r.edited_at, r.reply_body, r.replied_at, r.moderation_case_id,
			r.moderation_hidden_at, r.created_at""";

	Row row(ResultSet rs, int i) throws SQLException {
		String grade = rs.getString("grade_json");
		return new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), Rows.uuid(rs, "author_id"), Rows.uuid(rs, "booking_id"), Rows.uuid(rs, "enrolment_id"),
				rs.getString("country_code").trim(), rs.getInt("rating"), rs.getString("body"), AuthorRole.valueOf(rs.getString("author_role")),
				rs.getString("age_band"), (grade == null) ? null : this.json.readValue(grade, LABELS), rs.getString("subject_label"),
				ReviewStatus.valueOf(rs.getString("status")), Rows.instant(rs, "source_completed_at"), Rows.instant(rs, "edited_at"), rs.getString("reply_body"),
				Rows.instant(rs, "replied_at"), Rows.uuid(rs, "moderation_case_id"), Rows.instant(rs, "moderation_hidden_at"), Rows.instant(rs, "created_at"));
	}

	Optional<Row> find(UUID id, boolean lock) {
		if (id == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("select " + COLUMNS + " from tutor_reviews r where r.id = :id" + (lock ? " for update" : "")).param("id", id).query(this::row).optional();
	}

	Optional<Row> ofBooking(UUID bookingId) {
		return this.jdbc.sql("select " + COLUMNS + " from tutor_reviews r where r.booking_id = :id").param("id", bookingId).query(this::row).optional();
	}

	Optional<Row> ofEnrolment(UUID enrolmentId) {
		return this.jdbc.sql("select " + COLUMNS + " from tutor_reviews r where r.enrolment_id = :id").param("id", enrolmentId).query(this::row).optional();
	}

	/** One tutor's PUBLISHED reviews as a rating counts them: the number of different adults and the mean of each adult's own mean (one family counts once). */
	record Figures(int authors, Double average) {
	}

	Figures figures(UUID tutorId) {
		return this.jdbc.sql("""
				select count(*) as authors, round(avg(m)::numeric, 1) as average
				  from (select avg(rating) as m from tutor_reviews where tutor_id = :t and status = 'PUBLISHED' group by author_id) a""")
			.param("t", tutorId)
			.query((rs, i) -> new Figures(rs.getInt("authors"), (rs.getBigDecimal("average") == null) ? null : rs.getBigDecimal("average").doubleValue()))
			.single();
	}

	String gradeJson(Map<String, String> grade) {
		return (grade == null || grade.isEmpty()) ? null : this.json.writeValueAsString(grade);
	}

}

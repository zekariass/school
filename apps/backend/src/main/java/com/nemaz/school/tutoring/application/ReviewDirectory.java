package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tutoring.application.ReviewStore.Row;
import com.nemaz.school.tutors.TutorRatings;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link TutorRatings} for the directory (M50): what families said about a tutor, as far as it may be shown.
 * <ul>
 * <li>Nothing at all while {@code tutoring.reviews_enabled} is off in the country (no rating, no count of recent bookings, no reviews).</li>
 * <li>The <b>rating</b> (the mean of each adult's own mean: one family counts once; the count is the number of different adults) and the
 * <b>reviews</b> only when at least {@code tutoring.reviews_min_count} <b>different adults</b> wrote PUBLISHED reviews
 * (a review hidden by moderation or withdrawn is not one), so a single family is never picked out by its words or its stars.</li>
 * <li>"<b>Recently booked</b>" counts the <b>different adults (families)</b> with a COMPLETED lesson or a COMPLETED group enrolment (with a
 * held session whose share was not refunded) of the last 90 days, never holds, cancellations or refunds, and only from
 * {@code tutoring.recently_booked_min}.</li>
 * <li>Never an input of the directory's order (the order is relevance, the week of the last change and a daily rotation).</li>
 * </ul>
 */
@Component
class ReviewDirectory implements TutorRatings {

	/** The days "recently booked" looks back over. */
	static final int RECENT_DAYS = 90;

	private final JdbcClient jdbc;

	private final ReviewStore store;

	private final LessonSettings settings;

	private final Clock clock;

	ReviewDirectory(JdbcClient jdbc, ReviewStore store, LessonSettings settings, Clock clock) {
		this.jdbc = jdbc;
		this.store = store;
		this.settings = settings;
		this.clock = clock;
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, Summary> summaries(Collection<UUID> tutorIds, String countryCode) {
		Map<UUID, Summary> out = new HashMap<>();
		if (tutorIds.isEmpty() || !this.settings.reviewsEnabled(countryCode)) {
			return out;
		}
		Map<UUID, Rating> ratings = new HashMap<>();
		this.jdbc.sql("""
				select tutor_id, count(*) as n, round(avg(m)::numeric, 1) as avg
				  from (select tutor_id, avg(rating) as m from tutor_reviews where tutor_id in (:ids) and status = 'PUBLISHED' group by tutor_id, author_id) a
				 group by tutor_id having count(*) >= :min""")
			.param("ids", tutorIds)
			.param("min", this.settings.reviewsMinCount())
			.query((rs, i) -> ratings.put(Rows.uuid(rs, "tutor_id"), new Rating(rs.getBigDecimal("avg").doubleValue(), rs.getInt("n"))))
			.list();
		Map<UUID, Integer> booked = new HashMap<>();
		Timestamp since = Timestamp.from(this.clock.instant().minus(Duration.ofDays(RECENT_DAYS)));
		this.jdbc.sql("""
				select tutor_id, count(distinct booked_by) as n from (
				  select b.tutor_id, b.booked_by from tutoring_bookings b
				   where b.tutor_id in (:ids) and b.status = 'COMPLETED' and b.completed_at >= :since and b.booked_by is not null
				  union all
				  select e.tutor_id, e.booked_by from tutoring_group_enrolments e
				   where e.tutor_id in (:ids) and e.status = 'COMPLETED' and e.completed_at >= :since and e.booked_by is not null
				     and exists (select 1 from tutoring_group_sessions x where x.section_id = e.section_id and x.status = 'COMPLETED' and x.seq <= e.sessions_paid
				                    and not exists (select 1 from tutoring_refunds f where f.group_enrolment_id = e.id and f.group_session_id = x.id))
				) c group by tutor_id having count(distinct booked_by) >= :min""")
			.param("ids", tutorIds)
			.param("since", since)
			.param("min", this.settings.recentlyBookedMin())
			.query((rs, i) -> booked.put(Rows.uuid(rs, "tutor_id"), rs.getInt("n")))
			.list();
		for (UUID id : tutorIds) {
			if (ratings.containsKey(id) || booked.containsKey(id)) {
				out.put(id, new Summary(ratings.get(id), booked.get(id)));
			}
		}
		return out;
	}

	/** Whether the reviews of a tutor are shown to the public now (on in the country and at the minimum): the reporters' rule too. */
	boolean shown(UUID tutorId, String countryCode) {
		if (!this.settings.reviewsEnabled(countryCode)) {
			return false;
		}
		return this.store.figures(tutorId).authors() >= this.settings.reviewsMinCount();
	}

	@Override
	@Transactional(readOnly = true)
	public ReviewPage reviews(UUID tutorId, String countryCode, String cursor, Integer limit) {
		if (!shown(tutorId, countryCode)) {
			return new ReviewPage(List.of(), null);
		}
		int n = Cursors.clampLimit(limit);
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("t", tutorId);
		String keyset = "";
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				params.put("cAt", Timestamp.from(Instant.parse(parts.get(0))));
				params.put("cId", UUID.fromString(parts.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			keyset = " and (r.created_at, r.id) < (:cAt, :cId)";
		}
		params.put("n", n + 1);
		var query = this.jdbc.sql("select " + ReviewStore.COLUMNS + " from tutor_reviews r where r.tutor_id = :t and r.status = 'PUBLISHED'" + keyset
				+ " order by r.created_at desc, r.id desc limit :n");
		for (var e : params.entrySet()) {
			query = query.param(e.getKey(), e.getValue());
		}
		List<Row> rows = query.query(this.store::row).list();
		String next = null;
		if (rows.size() > n) {
			rows = new ArrayList<>(rows.subList(0, n));
			Row last = rows.get(rows.size() - 1);
			next = Cursors.encode(last.createdAt().toString(), last.id().toString());
		}
		return new ReviewPage(rows.stream()
			.map((r) -> new Review(r.id(), r.authorRole().name(), LessonReviewService.publicBand(r), r.grade(), r.subject(), r.rating(), r.body(),
					r.createdAt(), r.editedAt() != null, (r.replyBody() == null) ? null : new Reply(r.replyBody(), r.repliedAt())))
			.toList(), next);
	}

}

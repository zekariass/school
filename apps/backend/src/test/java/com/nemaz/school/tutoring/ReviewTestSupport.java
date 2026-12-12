package com.nemaz.school.tutoring;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/**
 * Tests of the reviews of tutors (M50): the marketplace, the group classes and the reviews switched on for the platform (and back to the
 * shipped defaults afterwards); lessons and enrolments completed with SQL (settlement has its own tests); every review removed first.
 */
abstract class ReviewTestSupport extends GroupTestSupport {

	static final String TEACHING_REVIEWS = "/api/v1/tutoring/teaching/reviews";

	static final String REVIEWS = "/api/v1/tutoring/reviews";

	static final List<String> REVIEW_KEYS = List.of("tutoring.reviews_enabled", "tutoring.review_window_days", "tutoring.reviews_min_count",
			"tutoring.recently_booked_min");

	@BeforeEach
	void reviewsOn() {
		resetReviewSettings();
		set("tutoring.reviews_enabled", true);
	}

	@AfterEach
	void reviewsOff() {
		// the subclass's after-each methods run before the superclasses': the reviews go before the bookings they point at
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("delete from tutor_reviews");
		});
		resetReviewSettings();
	}

	protected void resetReviewSettings() {
		for (String key : REVIEW_KEYS) {
			try {
				this.settings.clear(key, SettingScope.platform(), this.personas.platformAdmin().userId());
			}
			catch (com.nemaz.school.common.error.ApiException ex) {
				// nothing to clear
			}
		}
	}

	/** A paid lesson that was held: COMPLETED at {@code completedAt} (the settlement has its own tests). */
	protected UUID completedLesson(Persona family, UUID learner, Tutor tutor, Instant start, Instant completedAt) throws Exception {
		UUID booking = booked(family, learner, tutor, start);
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("update tutoring_bookings set status = 'COMPLETED', started_at = ?, completed_at = ?, settlement = 'TUTOR_PRESENT' where id = ?",
					Timestamp.from(start), Timestamp.from(completedAt), booking);
		});
		return booking;
	}

	protected UUID completedLesson(Persona family, UUID learner, Tutor tutor, Instant start) throws Exception {
		return completedLesson(family, learner, tutor, start, this.clock.instant());
	}

	/** An enrolment in a weekly time, paid, whose section completed with {@code held} of its sessions held. */
	protected UUID completedEnrolment(Persona family, UUID learner, Tutor tutor, int heldSessions, Instant completedAt) throws Exception {
		UUID classId = publishedClass(tutor, "Weekly maths", 1, 5, 40_000);
		UUID section = publishedSection(tutor, classId, 3, 11 + this.slot++, 2, null);
		UUID enrolment = enrolled(family, learner, section);
		List<UUID> sessions = sessionsOf(section);
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			for (int i = 0; i < sessions.size(); i++) {
				this.jdbc.update("update tutoring_group_sessions set status = ?, settled_at = ? where id = ?", (i < heldSessions) ? "COMPLETED" : "TUTOR_ABSENT",
						Timestamp.from(completedAt), sessions.get(i));
			}
			this.jdbc.update("update tutoring_group_sections set status = 'COMPLETED', completed_at = ? where id = ?", Timestamp.from(completedAt), section);
			this.jdbc.update("update tutoring_group_enrolments set status = 'COMPLETED', completed_at = ? where id = ?", Timestamp.from(completedAt), enrolment);
		});
		return enrolment;
	}

	/** The share of one held session of an enrolment was refunded (a recorded return): the session no longer counts as held. */
	protected void refundSession(UUID enrolment, int seq) {
		this.jdbc.update("""
				insert into tutoring_refunds (id, group_enrolment_id, group_session_id, payment_id, amount_minor, currency_code, reason_code, requested_at)
				select uuidv7(), e.id, x.id, e.payment_id, 1000, 'ETB', 'TUTOR_ABSENT', now()
				  from tutoring_group_enrolments e join tutoring_group_sessions x on x.section_id = e.section_id and x.seq = ?
				 where e.id = ?""", seq, enrolment);
	}

	protected JsonNode review(Persona who, UUID booking, int rating, String text, int status) throws Exception {
		java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
		body.put("rating", rating);
		body.put("text", text);
		return call(HttpMethod.POST, BOOKINGS + "/" + booking + "/review", who, body, status);
	}

	/** {@code count} different families each with one completed, reviewed lesson of the tutor (every family its own adult, each at a later hour). */
	/** The next free day (from day 12) for a lesson of this test's tutors. */
	private int slot = 0;

	protected List<UUID> reviewed(Tutor tutor, int count, int rating, String label) throws Exception {
		List<UUID> reviews = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			Persona family = adult(label + "-fam-" + i);
			UUID booking = completedLesson(family, learner(family, "Child" + i), tutor, at(12 + this.slot++, 10));
			reviews.add(id(review(family, booking, rating, label + " review " + i, 201)));
		}
		return reviews;
	}

	protected static final String SEARCH = "/api/v1/tutor-directory/search";

	/** The word each tutor of this test carries as its headline: a search for it finds the test's own tutors only (the shared database holds many). */
	private final java.util.Map<UUID, String> marks = new java.util.HashMap<>();

	@Override
	protected Tutor tutor(String label, int bufferMinutes, boolean minors, String... ageGroups) {
		Tutor tutor = super.tutor(label, bufferMinutes, minors, ageGroups);
		mark(tutor.id(), "zq" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
		return tutor;
	}

	private void mark(UUID tutorId, String word) {
		this.jdbc.update("update tutor_profiles set headline = ? where user_id = ?", word, tutorId);
		this.marks.put(tutorId, word);
	}

	/** Gives these tutors one and the same word, so that a search for it returns exactly them (their relative order is what is compared). */
	protected String shareWord(Tutor... tutors) {
		String word = "zq" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
		for (Tutor tutor : tutors) {
			mark(tutor.id(), word);
		}
		return word;
	}

	private JsonNode searchFor(Persona viewer, String word) throws Exception {
		return call(HttpMethod.GET, SEARCH + "?q=" + word + "&limit=20", viewer, null, 200);
	}

	/** The ids of the search for one word, in the directory's order. */
	protected List<String> searchOrder(Persona viewer, String word) throws Exception {
		List<String> ids = new ArrayList<>();
		searchFor(viewer, word).get("items").forEach((card) -> ids.add(card.get("tutorId").asString()));
		return ids;
	}

	/** The card of one tutor of this test, found through the tutor's own word (never by luck of the first page). */
	protected JsonNode card(Persona viewer, UUID tutor) throws Exception {
		JsonNode result = searchFor(viewer, this.marks.get(tutor));
		for (JsonNode card : result.get("items")) {
			if (tutor.toString().equals(card.get("tutorId").asString())) {
				return card;
			}
		}
		throw new AssertionError("tutor not in the search");
	}

	protected JsonNode publicReviews(Persona viewer, UUID tutor) throws Exception {
		return call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor + "/reviews", viewer, null, 200);
	}

}

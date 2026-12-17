package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.BookingModels.DisputeDecisionReason;
import com.nemaz.school.tutoring.application.BookingModels.DisputeReason;
import com.nemaz.school.tutoring.application.BookingModels.FamilyCancelReason;
import com.nemaz.school.tutoring.application.BookingModels.PlatformCancelReason;
import com.nemaz.school.tutoring.application.BookingModels.PlatformRefundReason;
import com.nemaz.school.tutoring.application.BookingModels.TutorCancelReason;
import com.nemaz.school.tutoring.application.LessonReferences;
import com.nemaz.school.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/**
 * M46b, the API gaps the web and phone screens found: the receipt of a paid lesson, the observer capability, closed reason lists, the
 * dispute note limit, readable references, the join answer's media format and the tutor's time zone on the directory profile.
 */
@IntegrationTest
class TutoringLessonApiGapsTest extends BookingTestSupport {

	private static final String REFERENCE = "^LSN-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$";

	private static final String RECEIPT_NUMBER = "^LRC-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$";

	@Test
	void theBookingAdultReadsTheReceiptOfAPaidLessonAndNobodyElseDoes() throws Exception {
		Tutor tutor = tutor("rcpt-tutor");
		Persona family = adult("rcpt-family");
		UUID learner = learner(family, "Receipted");
		UUID hold = held(family, learner, tutor, at(3, 10));
		// nothing was paid yet: no receipt (and the same answer for anybody who is not the booking adult)
		assertThat(code(call(HttpMethod.GET, BOOKINGS + "/" + hold + "/receipt", family, null, 404))).isEqualTo("tutoring.receipt_not_found");
		UUID booking = booked(family, learner, tutor, at(3, 12));
		UUID payment = this.jdbc.queryForObject("select payment_id from tutoring_bookings where id = ?", UUID.class, booking);
		JsonNode receipt = call(HttpMethod.GET, BOOKINGS + "/" + booking + "/receipt", family, null, 200);
		assertThat(receipt.get("bookingId").asString()).isEqualTo(booking.toString());
		assertThat(receipt.get("bookingReference").asString()).matches(REFERENCE).isEqualTo(LessonReferences.booking(booking));
		assertThat(receipt.get("number").asString()).matches(RECEIPT_NUMBER).isEqualTo(LessonReferences.receipt(payment));
		assertThat(receipt.get("tutor").get("id").asString()).isEqualTo(tutor.id().toString());
		assertThat(receipt.get("tutor").get("displayName").asString()).isNotBlank();
		assertThat(receipt.get("startsAt").asString()).isEqualTo(at(3, 12).toString());
		assertThat(receipt.get("timeZone").asString()).isEqualTo("UTC");
		assertThat(receipt.get("durationMinutes").asInt()).isEqualTo(60);
		assertThat(receipt.get("mediaFormat").asString()).isEqualTo("VIDEO");
		assertThat(receipt.get("amountMinor").asLong()).isEqualTo(35_000);
		assertThat(receipt.get("currencyCode").asString()).isEqualTo("ETB");
		assertThat(receipt.get("paidAt").asString()).isNotBlank();
		assertThat(receipt.get("providerCode").asString()).isEqualTo("SIMULATED");
		assertThat(receipt.get("bookingStatus").asString()).isEqualTo("CONFIRMED");
		assertThat(absent(receipt, "refund")).isTrue();
		// no child, no contact, no internal reference
		assertThat(receipt.toString()).doesNotContain("Receipted", family.userId().toString(), learner.toString(), reference(payment));
		// the tutor, another adult and the platform's own reads do not get it: the same 404 as an unknown booking
		assertThat(code(call(HttpMethod.GET, BOOKINGS + "/" + booking + "/receipt", tutor.persona(), null, 404))).isEqualTo("tutoring.booking_not_found");
		assertThat(code(call(HttpMethod.GET, BOOKINGS + "/" + booking + "/receipt", adult("rcpt-stranger"), null, 404))).isEqualTo("tutoring.booking_not_found");
		assertThat(code(call(HttpMethod.GET, BOOKINGS + "/" + UUID.randomUUID() + "/receipt", family, null, 404))).isEqualTo("tutoring.booking_not_found");
		call(HttpMethod.GET, BOOKINGS + "/" + booking + "/receipt", null, null, 401);
		// a receipt is not withdrawn by a cancellation: it says what became of the lesson
		call(HttpMethod.POST, BOOKINGS + "/" + booking + "/cancel", family, map("reasonCode", "NO_LONGER_NEEDED"), 200);
		JsonNode after = call(HttpMethod.GET, BOOKINGS + "/" + booking + "/receipt", family, null, 200);
		assertThat(after.get("bookingStatus").asString()).isEqualTo("CANCELLED");
		assertThat(after.get("refund").get("status").asString()).isEqualTo("REQUESTED");
		assertThat(after.get("number").asString()).isEqualTo(receipt.get("number").asString());
	}

	@Test
	void everyViewCarriesTheSameShortReadableReference() throws Exception {
		Tutor tutor = tutor("ref-tutor");
		Persona family = adult("ref-family");
		UUID learner = learner(family, "Referenced");
		JsonNode held = hold(family, learner, tutor, at(3, 10), 60, 201);
		UUID booking = id(held);
		String reference = held.get("reference").asString();
		assertThat(reference).matches(REFERENCE).isEqualTo(LessonReferences.booking(booking));
		pay(family, booking);
		assertThat(call(HttpMethod.GET, BOOKINGS + "/" + booking, family, null, 200).get("reference").asString()).isEqualTo(reference);
		assertThat(call(HttpMethod.GET, BOOKINGS, family, null, 200).get("items").get(0).get("reference").asString()).isEqualTo(reference);
		assertThat(call(HttpMethod.GET, LESSONS + "/" + booking, tutor.persona(), null, 200).get("reference").asString()).isEqualTo(reference);
		assertThat(call(HttpMethod.GET, LESSONS, tutor.persona(), null, 200).get("items").get(0).get("reference").asString()).isEqualTo(reference);
		Persona ops = admin("ref-ops");
		assertThat(call(HttpMethod.GET, PLATFORM + "/bookings/" + booking, ops, null, 200).get("reference").asString()).isEqualTo(reference);
		assertThat(call(HttpMethod.GET, PLATFORM + "/bookings?tutorId=" + tutor.id(), ops, null, 200).get("items").get(0).get("reference").asString())
			.isEqualTo(reference);
		// derived from the id alone: stable, and no two of a few thousand ids share one
		Set<String> codes = java.util.stream.IntStream.range(0, 3_000)
			.mapToObj((i) -> LessonReferences.booking(com.nemaz.school.common.id.Ids.newId()))
			.collect(Collectors.toSet());
		assertThat(codes).hasSize(3_000);
		assertThat(LessonReferences.booking(null)).isNull();
		assertThat(LessonReferences.booking(booking)).isEqualTo(LessonReferences.booking(booking));
	}

	@Test
	void theObserverCapabilityFollowsTheJoinWindowAndTheLearnersStanding() throws Exception {
		Tutor tutor = tutor("obs-tutor");
		Persona family = adult("obs-family");
		Instant start = at(2, 10);
		UUID hold = held(family, learner(family, "Watcher"), tutor, at(2, 14));
		assertThat(caps(family, hold).get("canObserve").asBoolean()).isFalse();
		UUID booking = booked(family, learner(family, "Watcher2"), tutor, start);
		// not before the window opens, and never while the join itself is closed
		JsonNode early = caps(family, booking);
		assertThat(early.get("canJoin").asBoolean()).isFalse();
		assertThat(early.get("canObserve").asBoolean()).isFalse();
		this.clock.moveTo(start.minus(Duration.ofMinutes(5)));
		JsonNode open = caps(family, booking);
		assertThat(open.get("canJoin").asBoolean()).isTrue();
		assertThat(open.get("canObserve").asBoolean()).isTrue();
		// what the capability promises, the join gives
		assertThat(join(family, booking, true).getStatus()).isEqualTo(200);
		assertThat(caps(family, booking).get("canObserve").asBoolean()).isTrue();
		// after the end of the lesson, and for a cancelled one, it is off with the join
		this.clock.moveTo(start.plus(Duration.ofMinutes(61)));
		JsonNode over = caps(family, booking);
		assertThat(over.get("canJoin").asBoolean()).isFalse();
		assertThat(over.get("canObserve").asBoolean()).isFalse();
		this.clock.moveTo(start.minus(Duration.ofMinutes(5)));
		call(HttpMethod.POST, LESSONS + "/" + booking + "/cancel", tutor.persona(), map("reasonCode", "TUTOR_UNAVAILABLE"), 200);
		JsonNode cancelled = caps(family, booking);
		assertThat(cancelled.get("canJoin").asBoolean()).isFalse();
		assertThat(cancelled.get("canObserve").asBoolean()).isFalse();
		assertThat(join(family, booking, true).getStatus()).isEqualTo(409);
	}

	@Test
	void theLearnerWhoMayNoLongerTakePartTakesTheObserverCapabilityWithIt() throws Exception {
		Tutor tutor = tutor("obs2-tutor");
		Persona family = adult("obs2-family");
		Instant start = at(2, 10);
		UUID learner = learner(family, "Gone");
		UUID booking = booked(family, learner, tutor, start);
		this.clock.moveTo(start.minus(Duration.ofMinutes(5)));
		assertThat(caps(family, booking).get("canObserve").asBoolean()).isTrue();
		// the learner's row is no longer the adult's to use (here: handed to somebody else), exactly what the join refuses
		this.tx.executeWithoutResult((s) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("update tutoring_learners set owner_user_id = ? where id = ?", tutor.id(), learner);
		});
		JsonNode now = caps(family, booking);
		assertThat(now.get("canObserve").asBoolean()).isFalse();
		assertThat(join(family, booking, true).getStatus()).isEqualTo(409);
	}

	@Test
	void theJoinAnswerNamesTheLessonsMediaFormat() throws Exception {
		Tutor tutor = tutor("fmt-tutor");
		Persona family = adult("fmt-family");
		Instant start = at(2, 10);
		UUID booking = booked(family, learner(family, "Formatted"), tutor, start);
		this.clock.moveTo(start.minus(Duration.ofMinutes(3)));
		for (boolean observe : new boolean[] { false, true }) {
			MockHttpServletResponse family1 = join(family, booking, observe);
			assertThat(family1.getStatus()).isEqualTo(200);
			assertThat(this.json.readTree(family1.getContentAsString()).get("mediaFormat").asString()).isEqualTo("VIDEO");
		}
		MockHttpServletResponse host = join(tutor.persona(), booking, false);
		assertThat(this.json.readTree(host.getContentAsString()).get("mediaFormat").asString()).isEqualTo("VIDEO");
		// the answer names the host seat's opaque reference (the family joined first: the seat existed already), never a user id
		String hostRef = this.json.readTree(host.getContentAsString()).get("hostRef").asString();
		assertThat(this.json.readTree(join(family, booking, false).getContentAsString()).get("hostRef").asString()).isEqualTo(hostRef);
		assertThat(hostRef).isNotEqualTo(tutor.id().toString()).doesNotContain(tutor.id().toString());
		assertThat(this.jdbc.queryForObject("""
				select s.seat_ref from classroom_seats s join classroom_rooms r on r.id = s.room_id
				 where r.owner_type = 'TUTORING_BOOKING' and r.owner_id = ? and s.role = 'HOST'""", String.class, booking)).isEqualTo(hostRef);
		// an audio lesson says AUDIO
		this.jdbc.update("update tutor_services set media_format = 'AUDIO' where id = ?", tutor.serviceId());
		Instant audioStart = at(2, 14);
		UUID audio = booked(family, learner(family, "Heard"), tutor, audioStart);
		assertThat(this.jdbc.queryForObject("select media_format from tutoring_bookings where id = ?", String.class, audio)).isEqualTo("AUDIO");
		this.clock.moveTo(audioStart.minus(Duration.ofMinutes(3)));
		assertThat(this.json.readTree(join(family, audio, false).getContentAsString()).get("mediaFormat").asString()).isEqualTo("AUDIO");
	}

	@Test
	void theReasonListsAreClosedAndMatchTheRulesOfEachRole() throws Exception {
		// the published enums are the allowedFor() lists, so the schema and the rule cannot drift apart
		for (CancelReason reason : CancelReason.values()) {
			assertThat(has(FamilyCancelReason.values(), reason)).as("family " + reason).isEqualTo(reason.allowedFor("FAMILY"));
			assertThat(has(TutorCancelReason.values(), reason)).as("tutor " + reason).isEqualTo(reason.allowedFor("TUTOR"));
			assertThat(has(PlatformCancelReason.values(), reason)).as("platform " + reason).isEqualTo(reason.allowedFor("PLATFORM"));
		}
		Tutor tutor = tutor("rsn-tutor");
		Persona family = adult("rsn-family");
		UUID booking = booked(family, learner(family, "Reasoned"), tutor, at(3, 10));
		// a code of another role, a system code and a code nobody knows are the same 400
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + booking + "/cancel", family, map("reasonCode", "SAFETY"), 400))).isEqualTo("tutoring.cancel_reason_invalid");
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + booking + "/cancel", family, map("reasonCode", "NOT_A_REASON"), 400)))
			.isEqualTo("tutoring.cancel_reason_invalid");
		assertThat(code(call(HttpMethod.POST, LESSONS + "/" + booking + "/cancel", tutor.persona(), map("reasonCode", "LEARNER_UNWELL"), 400)))
			.isEqualTo("tutoring.cancel_reason_invalid");
		Persona ops = admin("rsn-ops");
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/bookings/" + booking + "/cancel", ops, map("reasonCode", "NO_LONGER_NEEDED"), 400)))
			.isEqualTo("tutoring.cancel_reason_invalid");
		call(HttpMethod.POST, PLATFORM + "/bookings/" + booking + "/cancel", ops, map("reasonCode", "NOT_A_REASON"), 400);
		call(HttpMethod.POST, PLATFORM + "/bookings/" + booking + "/cancel", ops, map("reasonCode", null), 400);
		assertThat(status(booking)).isEqualTo("CONFIRMED");
		// refunds and decisions take their own closed lists: the old free pattern is not enough any more
		UUID completed = booked(family, learner(family, "Reasoned2"), tutor, at(3, 14));
		this.jdbc.update("update tutoring_bookings set status = 'COMPLETED', completed_at = ?, settlement = 'TUTOR_PRESENT' where id = ?",
				java.sql.Timestamp.from(this.clock.instant()), completed);
		call(HttpMethod.POST, PLATFORM + "/bookings/" + completed + "/refund", ops, map("reasonCode", "SAFETY_CASE"), 400);
		call(HttpMethod.POST, PLATFORM + "/bookings/" + completed + "/refund", ops, map("reasonCode", "safety"), 400);
		call(HttpMethod.POST, PLATFORM + "/bookings/" + completed + "/refund", ops, map(), 400);
		assertThat(status(completed)).isEqualTo("COMPLETED");
		call(HttpMethod.POST, PLATFORM + "/bookings/" + completed + "/refund", ops, map("reasonCode", PlatformRefundReason.GOODWILL.name()), 200);
		assertThat(status(completed)).isEqualTo("REFUNDED");
		assertThat(PlatformRefundReason.values()).extracting(Enum::name).containsExactly("SERVICE_FAILURE", "SAFETY", "PLATFORM_ERROR", "GOODWILL", "OTHER");
		assertThat(DisputeDecisionReason.values()).extracting(Enum::name)
			.containsExactly("TUTOR_ABSENT", "LESSON_CUT_SHORT", "TECHNICAL_PROBLEM", "NOT_AS_DESCRIBED", "CONDUCT", "NO_FAULT_FOUND", "OTHER");
		UUID disputed = booked(family, learner(family, "Reasoned3"), tutor, at(3, 16));
		this.jdbc.update("update tutoring_bookings set status = 'COMPLETED', completed_at = ?, settlement = 'TUTOR_PRESENT' where id = ?",
				java.sql.Timestamp.from(this.clock.instant()), disputed);
		call(HttpMethod.POST, BOOKINGS + "/" + disputed + "/dispute", family, map("reasonCode", DisputeReason.OTHER.name()), 200);
		call(HttpMethod.POST, PLATFORM + "/bookings/" + disputed + "/dispute-decision", ops, map("outcome", "COMPLETED", "reasonCode", "TAUGHT"), 400);
		call(HttpMethod.POST, PLATFORM + "/bookings/" + disputed + "/dispute-decision", ops, map("outcome", "COMPLETED", "reasonCode", "NO_FAULT_FOUND"), 200);
		assertThat(this.jdbc.queryForObject("select decision_reason from tutoring_disputes where booking_id = ?", String.class, disputed)).isEqualTo("NO_FAULT_FOUND");
	}

	@Test
	void aDisputeNoteMayBeAThousandCharactersAndNoMore() throws Exception {
		Tutor tutor = tutor("note-tutor");
		Persona family = adult("note-family");
		UUID learner = learner(family, "Noted");
		UUID within = booked(family, learner, tutor, at(3, 10));
		UUID over = booked(family, learner, tutor, at(3, 14));
		for (UUID b : new UUID[] { within, over }) {
			this.jdbc.update("update tutoring_bookings set status = 'COMPLETED', completed_at = ?, settlement = 'TUTOR_PRESENT' where id = ?",
					java.sql.Timestamp.from(this.clock.instant()), b);
		}
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + over + "/dispute", family, map("reasonCode", "OTHER", "note", "n".repeat(1001)), 400)))
			.isEqualTo("validation_failed");
		assertThat(code(call(HttpMethod.POST, BOOKINGS + "/" + over + "/dispute", family, map("reasonCode", "OTHER", "note", "n".repeat(2000)), 400)))
			.isEqualTo("validation_failed");
		assertThat(status(over)).isEqualTo("COMPLETED");
		call(HttpMethod.POST, BOOKINGS + "/" + within + "/dispute", family, map("reasonCode", "OTHER", "note", "n".repeat(1000)), 200);
		assertThat(this.jdbc.queryForObject("select char_length(note) from tutoring_disputes where booking_id = ?", Integer.class, within)).isEqualTo(1000);
	}

	@Test
	void theDirectoryProfileNamesTheTutorsTimeZone() throws Exception {
		Tutor tutor = tutor("zone-tutor");
		Persona family = adult("zone-family");
		JsonNode profile = call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id(), family, null, 200);
		assertThat(profile.get("timeZone").asString()).isEqualTo("UTC");
		// the zone of the availability, as the slots answer in
		this.jdbc.update("update tutor_availability set timezone = 'Africa/Nairobi' where tutor_id = ?", tutor.id());
		profile = call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id(), family, null, 200);
		assertThat(profile.get("timeZone").asString()).isEqualTo("Africa/Nairobi");
		JsonNode slots = call(HttpMethod.GET, "/api/v1/tutor-directory/tutors/" + tutor.id() + "/services/" + tutor.serviceId() + "/slots?duration=60&from="
				+ at(2, 0) + "&to=" + at(3, 0), family, null, 200);
		assertThat(slots.get("timeZone").asString()).isEqualTo(profile.get("timeZone").asString());
	}

	@Test
	void aRefusedHoldForTheFamilyNoticeCarriesTheVersionToAccept() throws Exception {
		Tutor tutor = tutor("notice-tutor");
		Persona family = unnoticedAdult("notice-family");
		JsonNode refused = hold(family, learner(family, "Noticed"), tutor, at(3, 10), 60, 409);
		assertThat(code(refused)).isEqualTo("tutoring.family_notice_required");
		JsonNode notice = call(HttpMethod.GET, FAMILY_NOTICE, family, null, 200);
		assertThat(refused.get("familyNoticeVersionId").asString()).isEqualTo(notice.get("versionId").asString());
	}

	private JsonNode caps(Persona family, UUID booking) throws Exception {
		return call(HttpMethod.GET, BOOKINGS + "/" + booking, family, null, 200).get("capabilities");
	}

	private static boolean has(Enum<?>[] values, CancelReason reason) {
		return Arrays.stream(values).anyMatch((v) -> v.name().equals(reason.name()));
	}

}

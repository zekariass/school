package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.BookingModels.DisputeDecisionReason;
import com.nemaz.school.tutoring.application.BookingModels.PlatformRefundReason;
import com.nemaz.school.tutoring.application.GroupDisputes;
import com.nemaz.school.tutoring.application.GroupModels.DisputeOutcome;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/**
 * M47c: a family disputes a held group session (the window's edges, once per enrolment and session, the share held back while the dispute
 * is open), operations decide it both ways (before and after the hold, from pending, released at once), finance refunds settled sessions
 * (before and after release, the cap, the batch's second person), the own-lesson rule, the generic notices and what each side sees.
 */
@IntegrationTest
class GroupDisputesTest extends GroupTestSupport {

	static final String GROUP_DISPUTES = PLATFORM + "/group-disputes";

	@Autowired
	GroupDisputes disputes;

	@BeforeEach
	void presets() {
		set("classroom.presets.group_learner_video", "grp_learner_v");
		set("classroom.presets.learner_video", "one_learner_v");
		set("classroom.presets.host_video", "host_v");
	}

	private Instant startOf(UUID session) {
		return this.jdbc.queryForObject("select starts_at from tutoring_group_sessions where id = ?", java.sql.Timestamp.class, session).toInstant();
	}

	private Instant settledAt(UUID session) {
		return this.jdbc.queryForObject("select settled_at from tutoring_group_sessions where id = ?", java.sql.Timestamp.class, session).toInstant();
	}

	private String sessionStatus(UUID session) {
		return this.jdbc.queryForObject("select status from tutoring_group_sessions where id = ?", String.class, session);
	}

	/** The tutor hosts the whole session (verified presence), the room is reconciled and the settlement runs: the session is COMPLETED. */
	private void teach(Tutor tutor, UUID session) throws Exception {
		Instant start = startOf(session);
		this.clock.moveTo(start.minus(Duration.ofMinutes(2)));
		assertThat(joinSession(tutor.persona(), session, false).getStatus()).isEqualTo(200);
		presentInSession(session, tutor.id(), start, start.plus(Duration.ofMinutes(60)));
		reconciledSession(session);
		this.clock.moveTo(start.plus(Duration.ofMinutes(80)));
		this.groupJobs.settle();
		assertThat(sessionStatus(session)).isEqualTo("COMPLETED");
	}

	private String dispute(UUID enrolment, UUID session) {
		return ENROLMENTS + "/" + enrolment + "/sessions/" + session + "/dispute";
	}

	private UUID disputeId(UUID enrolment, UUID session) {
		return this.jdbc.queryForObject("select id from tutoring_disputes where group_enrolment_id = ? and group_session_id = ?", UUID.class, enrolment, session);
	}

	private static JsonNode sessionOf(JsonNode enrolmentView, UUID session) {
		for (JsonNode s : enrolmentView.get("sessions")) {
			if (s.get("id").asString().equals(session.toString())) {
				return s;
			}
		}
		throw new AssertionError("no session " + session);
	}

	private Boolean reversalFromReleased(UUID enrolment, UUID session) {
		return this.jdbc.queryForObject("""
				select from_released from tutor_wallet_entries where group_enrolment_id = ? and group_session_id = ? and entry_type = 'REVERSAL'""", Boolean.class,
				enrolment, session);
	}

	private CurrentUser as(UUID userId) {
		return new CurrentUser(userId, Ids.newId(), Locale.ENGLISH, List.of());
	}

	@Test
	void aFamilyDisputesAHeldSessionOnceInsideTheHoldAndItsShareWaitsUntilOperationsDecide() throws Exception {
		Tutor tutor = tutor("gd-window-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Algebra circle", 1, 4, 40_000), 3, 10, 2, null);
		List<UUID> sessions = sessionsOf(section);
		Persona first = adult("gd-window-a");
		Persona second = adult("gd-window-b");
		UUID a = enrolled(first, learner(first, "Abel"), section);
		UUID b = enrolled(second, learner(second, "Beti"), section);
		// not before the session took place
		assertThat(code(call(HttpMethod.POST, dispute(a, sessions.get(0)), first, map("reasonCode", "TUTOR_ABSENT"), 409)))
			.isEqualTo("tutoring.group_session_not_disputable");
		teach(tutor, sessions.get(0));
		Instant until = settledAt(sessions.get(0)).plus(Duration.ofDays(3));
		JsonNode view = call(HttpMethod.GET, ENROLMENTS + "/" + a, first, null, 200);
		assertThat(sessionOf(view, sessions.get(0)).get("canDispute").asBoolean()).isTrue();
		assertThat(Instant.parse(sessionOf(view, sessions.get(0)).get("disputeUntil").asString())).isEqualTo(until);
		assertThat(sessionOf(view, sessions.get(1)).get("canDispute").asBoolean()).isFalse();
		// nobody but the booking adult; a session of another weekly time is not this enrolment's
		assertThat(code(call(HttpMethod.POST, dispute(a, sessions.get(0)), second, map("reasonCode", "OTHER"), 404))).isEqualTo("tutoring.group_enrolment_not_found");
		assertThat(code(call(HttpMethod.POST, dispute(a, UUID.randomUUID()), first, map("reasonCode", "OTHER"), 404))).isEqualTo("tutoring.group_session_not_found");
		assertThat(code(call(HttpMethod.POST, dispute(a, sessions.get(0)), tutor.persona(), map("reasonCode", "OTHER"), 404)))
			.isEqualTo("tutoring.group_enrolment_not_found");
		// a note of at most 1,000 characters, a reason from the closed list
		call(HttpMethod.POST, dispute(a, sessions.get(0)), first, map("reasonCode", "OTHER", "note", "x".repeat(1001)), 400);
		call(HttpMethod.POST, dispute(a, sessions.get(0)), first, map("reasonCode", "SOMETHING_ELSE"), 400);
		// the last instant inside the window: accepted; the window's end itself belongs to the release
		this.clock.moveTo(until.minusSeconds(1));
		JsonNode disputed = call(HttpMethod.POST, dispute(a, sessions.get(0)), first, map("reasonCode", "LESSON_CUT_SHORT", "note", "The tutor left after twenty minutes"),
				200);
		JsonNode mine = sessionOf(disputed, sessions.get(0));
		assertThat(mine.get("canDispute").asBoolean()).isFalse();
		assertThat(mine.get("dispute").get("status").asString()).isEqualTo("OPEN");
		assertThat(mine.get("dispute").get("reasonCode").asString()).isEqualTo("LESSON_CUT_SHORT");
		assertThat(disputed.toString()).doesNotContain("twenty minutes");
		assertThat(code(call(HttpMethod.POST, dispute(a, sessions.get(0)), first, map("reasonCode", "OTHER"), 409))).isEqualTo("tutoring.group_session_already_disputed");
		this.clock.moveTo(until);
		assertThat(code(call(HttpMethod.POST, dispute(b, sessions.get(0)), second, map("reasonCode", "OTHER"), 409))).isEqualTo("tutoring.group_dispute_window_passed");
		// the tutor is told (generic) and sees that a dispute waits, never who or why
		assertThat(notices(tutor.id(), "TUTORING_GROUP_SESSION_DISPUTED")).isEqualTo(1);
		JsonNode tutorView = call(HttpMethod.GET, TEACHING + "/group-sections/" + section, tutor.persona(), null, 200);
		assertThat(tutorView.get("sessions").get(0).get("openDisputes").asInt()).isEqualTo(1);
		assertThat(tutorView.get("sessions").get(1).get("openDisputes").asInt()).isZero();
		assertThat(tutorView.toString()).doesNotContain("twenty minutes", "LESSON_CUT_SHORT");
		// the hold passed: the undisputed share is released, the disputed one waits (the job runs twice: still once)
		assertThat(this.groupJobs.settle()).isEqualTo(1);
		assertThat(this.groupJobs.settle()).isZero();
		assertThat(groupLedger(b, sessions.get(0), "EARNING_RELEASED")).isEqualTo(34_000);
		assertThat(groupLedger(a, sessions.get(0), "EARNING_RELEASED")).isZero();
		// operations read the note in the single read only; the queue shows none
		Persona ops = admin("gd-window-ops");
		JsonNode queue = call(HttpMethod.GET, GROUP_DISPUTES + "?status=OPEN&limit=100", ops, null, 200);
		JsonNode row = null;
		for (JsonNode r : queue.get("items")) {
			if (r.get("enrolmentId").asString().equals(a.toString())) {
				row = r;
			}
		}
		assertThat(row).isNotNull();
		assertThat(absent(row, "note")).isTrue();
		assertThat(row.get("shareMinor").asLong()).isEqualTo(40_000);
		assertThat(row.get("released").asBoolean()).isFalse();
		UUID disputeId = id(row);
		assertThat(call(HttpMethod.GET, GROUP_DISPUTES + "/" + disputeId, ops, null, 200).get("note").asString()).isEqualTo("The tutor left after twenty minutes");
		assertThat(count("select count(*) from audit_logs where action = 'tutoring.group_dispute.read' and target_id = ?", disputeId)).isEqualTo(1);
		// decided for the tutor after the hold: released at once, once
		JsonNode decided = call(HttpMethod.POST, GROUP_DISPUTES + "/" + disputeId + "/decision", ops, map("outcome", "COMPLETED", "reasonCode", "NO_FAULT_FOUND"), 200);
		assertThat(decided.get("status").asString()).isEqualTo("DECIDED");
		assertThat(decided.get("released").asBoolean()).isTrue();
		assertThat(groupLedger(a, sessions.get(0), "EARNING_RELEASED")).isEqualTo(34_000);
		assertThat(this.groupJobs.settle()).isZero();
		assertThat(code(call(HttpMethod.POST, GROUP_DISPUTES + "/" + disputeId + "/decision", ops, map("outcome", "REFUNDED", "reasonCode", "OTHER"), 409)))
			.isEqualTo("tutoring.invalid_state");
		assertThat(notices(first.userId(), "TUTORING_GROUP_DISPUTE_DECIDED")).isEqualTo(1);
		assertThat(notices(tutor.id(), "TUTORING_GROUP_DISPUTE_DECIDED")).isEqualTo(1);
		assertThat(refunded(a)).isZero();
		// the family sees the outcome in the app (never the note)
		JsonNode after = call(HttpMethod.GET, ENROLMENTS + "/" + a, first, null, 200);
		assertThat(sessionOf(after, sessions.get(0)).get("dispute").get("outcome").asString()).isEqualTo("COMPLETED");
		// the notices are generic: no note, no reason
		String texts = String.join("\n", this.jdbc.queryForList("""
				select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where type_code like 'TUTORING_GROUP_%'""",
				String.class));
		assertThat(texts).doesNotContain("twenty minutes", "LESSON_CUT_SHORT", "NO_FAULT_FOUND", "Algebra", "Abel");
	}

	@Test
	void aDisputeDecidedForTheFamilyIsRefundedAndReversedFromPendingBeforeOrAfterTheHold() throws Exception {
		Tutor tutor = tutor("gd-refund-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Physics circle", 1, 4, 40_000), 3, 10, 2, null);
		List<UUID> sessions = sessionsOf(section);
		Persona family = adult("gd-refund-family");
		UUID enrolment = enrolled(family, learner(family, "Kidus"), section);
		teach(tutor, sessions.get(0));
		call(HttpMethod.POST, dispute(enrolment, sessions.get(0)), family, map("reasonCode", "TUTOR_ABSENT"), 200);
		UUID disputeId = disputeId(enrolment, sessions.get(0));
		// a platform refund of a session with an open dispute is refused: decide the dispute first
		Persona finance = admin("gd-refund-finance");
		assertThat(code(call(HttpMethod.POST, PLATFORM_GROUPS + "/group-enrolments/" + enrolment + "/refund", finance,
				map("sessionIds", List.of(sessions.get(0)), "reasonCode", "GOODWILL"), 409))).isEqualTo("tutoring.group_session_disputed");
		// nobody decides about their own class: the tutor (a direct call: the endpoint's permission is a separate matter)
		assertThatThrownBy(() -> this.disputes.decide(as(tutor.id()), disputeId, DisputeOutcome.REFUNDED, DisputeDecisionReason.TUTOR_ABSENT))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("tutoring.own_lesson"));
		assertThatThrownBy(() -> this.disputes.decide(as(family.userId()), disputeId, DisputeOutcome.REFUNDED, DisputeDecisionReason.TUTOR_ABSENT))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("tutoring.own_lesson"));
		// the hold passes while it is open: nothing is released
		this.clock.advance(Duration.ofDays(4));
		assertThat(this.groupJobs.settle()).isZero();
		Persona ops = admin("gd-refund-ops");
		call(HttpMethod.POST, GROUP_DISPUTES + "/" + disputeId + "/decision", ops, map("outcome", "REFUNDED", "reasonCode", "TUTOR_ABSENT"), 200);
		// a refund of the share, reversed from what was still pending (never released), no commission on it
		assertThat(refunded(enrolment)).isEqualTo(40_000);
		assertThat(this.jdbc.queryForObject("select reason_code from tutoring_refunds where group_enrolment_id = ? and group_session_id = ?", String.class, enrolment,
				sessions.get(0))).isEqualTo("DISPUTE_UPHELD");
		assertThat(groupLedger(enrolment, sessions.get(0), "REVERSAL")).isEqualTo(34_000);
		assertThat(reversalFromReleased(enrolment, sessions.get(0))).isFalse();
		assertThat(groupLedger(enrolment, sessions.get(0), "COMMISSION_REVERSAL")).isEqualTo(6_000);
		assertThat(this.groupJobs.settle()).isZero();
		assertThat(groupLedger(enrolment, sessions.get(0), "EARNING_RELEASED")).isZero();
		JsonNode wallet = call(HttpMethod.GET, WALLET, tutor.persona(), null, 200).get("balances").get(0);
		assertThat(wallet.get("pendingMinor").asLong()).isZero();
		assertThat(wallet.get("availableMinor").asLong()).isZero();
		assertThat(wallet.get("commissionTotalMinor").asLong()).isZero();
		JsonNode view = call(HttpMethod.GET, ENROLMENTS + "/" + enrolment, family, null, 200);
		assertThat(sessionOf(view, sessions.get(0)).get("refunded").asBoolean()).isTrue();
		assertThat(sessionOf(view, sessions.get(0)).get("dispute").get("outcome").asString()).isEqualTo("REFUNDED");
		// it goes through the finance steps like every refund; the family is told when it is returned
		UUID refund = this.jdbc.queryForObject("select id from tutoring_refunds where group_enrolment_id = ? and group_session_id = ?", UUID.class, enrolment,
				sessions.get(0));
		call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/approve", finance, null, 200);
		call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/record", admin("gd-refund-finance-2"), map("returnReference", "GD-1"), 200);
		assertThat(notices(family.userId(), "TUTORING_REFUND_RECORDED")).isEqualTo(1);
		// a second session decided for the tutor before the hold passed is released by the job at its time
		teach(tutor, sessions.get(1));
		call(HttpMethod.POST, dispute(enrolment, sessions.get(1)), family, map("reasonCode", "OTHER"), 200);
		call(HttpMethod.POST, GROUP_DISPUTES + "/" + disputeId(enrolment, sessions.get(1)) + "/decision", ops,
				map("outcome", "COMPLETED", "reasonCode", "NO_FAULT_FOUND"), 200);
		assertThat(groupLedger(enrolment, sessions.get(1), "EARNING_RELEASED")).isZero();
		this.clock.advance(Duration.ofDays(3).plusMinutes(1));
		assertThat(this.groupJobs.settle()).isEqualTo(1);
		assertThat(groupLedger(enrolment, sessions.get(1), "EARNING_RELEASED")).isEqualTo(34_000);
	}

	@Test
	void financeRefundsSettledSessionsOnceNeverMoreThanPaidWithASecondPersonForTheBatchAndReversesFromTheRightBalance() throws Exception {
		Tutor tutor = tutor("gd-finance-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Chemistry circle", 1, 4, 40_000), 3, 10, 3, null);
		List<UUID> sessions = sessionsOf(section);
		Persona family = adult("gd-finance-family");
		UUID enrolment = enrolled(family, learner(family, "Liya"), section);
		teach(tutor, sessions.get(0));
		teach(tutor, sessions.get(1));
		// the first session's earning was released when the second was settled (a week later)
		assertThat(groupLedger(enrolment, sessions.get(0), "EARNING_RELEASED")).isEqualTo(34_000);
		assertThat(groupLedger(enrolment, sessions.get(1), "EARNING_RELEASED")).isZero();
		Persona finance = admin("gd-finance-1");
		String refund = PLATFORM_GROUPS + "/group-enrolments/" + enrolment + "/refund";
		// what can be refunded: sessions that took place and that the enrolment paid for, each once
		assertThat(code(call(HttpMethod.POST, refund, finance, map("sessionIds", List.of(sessions.get(2)), "reasonCode", "GOODWILL"), 409)))
			.isEqualTo("tutoring.group_session_not_refundable");
		assertThat(code(call(HttpMethod.POST, refund, finance, map("sessionIds", List.of(sessions.get(0), sessions.get(0)), "reasonCode", "GOODWILL"), 400)))
			.isEqualTo("tutoring.group_refund_invalid");
		call(HttpMethod.POST, refund, finance, map("sessionIds", List.of(), "reasonCode", "GOODWILL"), 400);
		assertThat(code(call(HttpMethod.POST, refund, finance, map("sessionIds", List.of(UUID.randomUUID()), "reasonCode", "GOODWILL"), 404)))
			.isEqualTo("tutoring.group_session_not_found");
		JsonNode detail = call(HttpMethod.GET, PLATFORM_GROUPS + "/group-enrolments/" + enrolment, finance, null, 200);
		assertThat(detail.get("sessions").get(0).get("refundable").asBoolean()).isTrue();
		assertThat(detail.get("sessions").get(0).get("released").asBoolean()).isTrue();
		assertThat(detail.get("sessions").get(2).get("refundable").asBoolean()).isFalse();
		// two sessions in one decision: 80,000 is above the threshold although each row (40,000) is below it
		set("tutoring.refund_second_approval_minor", 50_000);
		JsonNode refunded = call(HttpMethod.POST, refund, finance, map("sessionIds", List.of(sessions.get(0), sessions.get(1)), "reasonCode", "SERVICE_FAILURE"), 200);
		assertThat(refunded.get("sessions").get(0).get("refunded").asBoolean()).isTrue();
		assertThat(refunded.get("sessions").get(0).get("refundable").asBoolean()).isFalse();
		assertThat(refunded(enrolment)).isEqualTo(80_000);
		// reversed when decided: the released share from the available balance, the pending one from pending
		assertThat(reversalFromReleased(enrolment, sessions.get(0))).isTrue();
		assertThat(reversalFromReleased(enrolment, sessions.get(1))).isFalse();
		assertThat(groupLedger(enrolment, sessions.get(0), "COMMISSION_REVERSAL")).isEqualTo(6_000);
		JsonNode wallet = call(HttpMethod.GET, WALLET, tutor.persona(), null, 200).get("balances").get(0);
		assertThat(wallet.get("availableMinor").asLong()).isZero();
		assertThat(wallet.get("pendingMinor").asLong()).isZero();
		assertThat(notices(tutor.id(), "TUTORING_GROUP_EARNING_REVERSED")).isEqualTo(1);
		// the pending share is never released afterwards
		this.clock.advance(Duration.ofDays(4));
		assertThat(this.groupJobs.settle()).isZero();
		// each share once: never more than paid
		assertThat(code(call(HttpMethod.POST, refund, finance, map("sessionIds", List.of(sessions.get(0)), "reasonCode", "GOODWILL"), 409)))
			.isEqualTo("tutoring.group_refund_exceeds_paid");
		List<UUID> rows = this.jdbc.queryForList("select id from tutoring_refunds where group_enrolment_id = ? order by group_session_id", UUID.class, enrolment);
		assertThat(rows).hasSize(2);
		assertThat(this.jdbc.queryForObject("select count(distinct batch_id) from tutoring_refunds where group_enrolment_id = ?", Integer.class, enrolment))
			.isEqualTo(1);
		// the batch's second person: the approver does not record it
		for (UUID r : rows) {
			JsonNode approved = call(HttpMethod.POST, PLATFORM + "/refunds/" + r + "/approve", finance, null, 200);
			assertThat(approved.get("secondPersonRequired").asBoolean()).isTrue();
			assertThat(code(call(HttpMethod.POST, PLATFORM + "/refunds/" + r + "/record", finance, map("returnReference", "GD-2"), 409)))
				.isEqualTo("tutoring.refund_second_person");
			call(HttpMethod.POST, PLATFORM + "/refunds/" + r + "/record", admin("gd-finance-2"), map("returnReference", "GD-2"), 200);
		}
		// the last session, taught later, cannot be refunded beyond what was paid: a whole-payment refund written meanwhile leaves no room
		teach(tutor, sessions.get(2));
		UUID payment = this.jdbc.queryForObject("select payment_id from tutoring_group_enrolments where id = ?", UUID.class, enrolment);
		this.jdbc.update("""
				insert into tutoring_refunds (group_enrolment_id, payment_id, amount_minor, currency_code, reason_code, requested_at)
				values (?, ?, 20000, 'ETB', 'TEST_CAP', now())""", enrolment, payment);
		assertThat(code(call(HttpMethod.POST, refund, finance, map("sessionIds", List.of(sessions.get(2)), "reasonCode", "GOODWILL"), 409)))
			.isEqualTo("tutoring.group_refund_exceeds_paid");
		assertThat(refunded(enrolment)).isEqualTo(100_000);
	}

	@Test
	void splittingARefundIntoSeveralCallsStillNeedsTheSecondPersonOnceTheTotalCrossesTheThreshold() throws Exception {
		Tutor tutor = tutor("gd-split-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Split circle", 1, 4, 40_000), 3, 10, 2, null);
		List<UUID> sessions = sessionsOf(section);
		Persona family = adult("gd-split-family");
		UUID enrolment = enrolled(family, learner(family, "Split"), section);
		teach(tutor, sessions.get(0));
		teach(tutor, sessions.get(1));
		set("tutoring.refund_second_approval_minor", 50_000);
		Persona finance = admin("gd-split-finance");
		String refund = PLATFORM_GROUPS + "/group-enrolments/" + enrolment + "/refund";
		// the first call alone (40,000) is under the threshold: one person approves and records it
		call(HttpMethod.POST, refund, finance, map("sessionIds", List.of(sessions.get(0)), "reasonCode", "GOODWILL"), 200);
		UUID first = this.jdbc.queryForObject("select id from tutoring_refunds where group_enrolment_id = ? and group_session_id = ?", UUID.class, enrolment,
				sessions.get(0));
		assertThat(call(HttpMethod.POST, PLATFORM + "/refunds/" + first + "/approve", finance, null, 200).get("secondPersonRequired").asBoolean()).isFalse();
		call(HttpMethod.POST, PLATFORM + "/refunds/" + first + "/record", finance, map("returnReference", "SPLIT-1"), 200);
		// a second call (another 40,000) brings the payment's total to 80,000: above it, whatever the number of calls
		call(HttpMethod.POST, refund, finance, map("sessionIds", List.of(sessions.get(1)), "reasonCode", "GOODWILL"), 200);
		UUID second = this.jdbc.queryForObject("select id from tutoring_refunds where group_enrolment_id = ? and group_session_id = ?", UUID.class, enrolment,
				sessions.get(1));
		assertThat(this.jdbc.queryForObject("select count(distinct batch_id) from tutoring_refunds where group_enrolment_id = ?", Integer.class, enrolment))
			.isEqualTo(2);
		assertThat(call(HttpMethod.POST, PLATFORM + "/refunds/" + second + "/approve", finance, null, 200).get("secondPersonRequired").asBoolean()).isTrue();
		assertThat(code(call(HttpMethod.POST, PLATFORM + "/refunds/" + second + "/record", finance, map("returnReference", "SPLIT-2"), 409)))
			.isEqualTo("tutoring.refund_second_person");
		call(HttpMethod.POST, PLATFORM + "/refunds/" + second + "/record", admin("gd-split-finance-2"), map("returnReference", "SPLIT-2"), 200);
	}

	@Test
	void aDisputeDecisionTakesAReasonOfItsOutcomeAndARefundNeverExceedsThePayment() throws Exception {
		// the reason fits the outcome, here and for lessons (checked before anything is read)
		assertThatThrownBy(() -> this.disputes.decide(as(UUID.randomUUID()), UUID.randomUUID(), DisputeOutcome.COMPLETED, DisputeDecisionReason.TUTOR_ABSENT))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("tutoring.dispute_reason_invalid"));
		assertThatThrownBy(() -> this.disputes.decide(as(UUID.randomUUID()), UUID.randomUUID(), DisputeOutcome.REFUNDED, DisputeDecisionReason.NO_FAULT_FOUND))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("tutoring.dispute_reason_invalid"));
		assertThatThrownBy(() -> this.platform.decideDispute(as(UUID.randomUUID()), UUID.randomUUID(),
				com.nemaz.school.tutoring.application.BookingModels.BookingStatus.COMPLETED, "CONDUCT"))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("tutoring.dispute_reason_invalid"));
		assertThatThrownBy(() -> this.platform.decideDispute(as(UUID.randomUUID()), UUID.randomUUID(),
				com.nemaz.school.tutoring.application.BookingModels.BookingStatus.REFUNDED, "NO_FAULT_FOUND"))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("tutoring.dispute_reason_invalid"));
		// a dispute decided for the family is capped like a refund: what is owed back already leaves no room for this share
		Tutor tutor = tutor("gd-capdecide-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Capped circle", 1, 4, 40_000), 3, 10, 1, null);
		UUID session = sessionsOf(section).get(0);
		Persona family = adult("gd-capdecide-family");
		UUID enrolment = enrolled(family, learner(family, "Capped"), section);
		teach(tutor, session);
		call(HttpMethod.POST, dispute(enrolment, session), family, map("reasonCode", "TUTOR_ABSENT"), 200);
		UUID payment = this.jdbc.queryForObject("select payment_id from tutoring_group_enrolments where id = ?", UUID.class, enrolment);
		this.jdbc.update("""
				insert into tutoring_refunds (group_enrolment_id, payment_id, amount_minor, currency_code, reason_code, requested_at)
				values (?, ?, 10000, 'ETB', 'TEST_CAP', now())""", enrolment, payment);
		Persona ops = admin("gd-capdecide-ops");
		String decision = GROUP_DISPUTES + "/" + disputeId(enrolment, session) + "/decision";
		assertThat(code(call(HttpMethod.POST, decision, ops, map("outcome", "COMPLETED", "reasonCode", "TUTOR_ABSENT"), 400))).isEqualTo("tutoring.dispute_reason_invalid");
		assertThat(code(call(HttpMethod.POST, decision, ops, map("outcome", "REFUNDED", "reasonCode", "TUTOR_ABSENT"), 409))).isEqualTo("tutoring.group_refund_exceeds_paid");
		// nothing of the refused decision stays: the dispute is still open, no refund of the session, no reversal
		assertThat(count("select count(*) from tutoring_disputes where group_enrolment_id = ? and status = 'OPEN'", enrolment)).isEqualTo(1);
		assertThat(refunded(enrolment)).isEqualTo(10_000);
		assertThat(groupLedger(enrolment, session, "REVERSAL")).isZero();
		// keeping it paid to the tutor is still possible
		call(HttpMethod.POST, decision, ops, map("outcome", "COMPLETED", "reasonCode", "NO_FAULT_FOUND"), 200);
	}

	@Test
	void theBookingAdultAndPayerNeverDecideOrRefundTheirOwnEnrolment() throws Exception {
		Tutor tutor = tutor("gd-own-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Own circle", 1, 4, 40_000), 3, 10, 1, null);
		UUID session = sessionsOf(section).get(0);
		Persona adminFamily = admin("gd-own-admin-family");
		this.personas.setDateOfBirth(adminFamily.userId(), java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusYears(40));
		acceptNotice(adminFamily);
		UUID enrolment = enrolled(adminFamily, learner(adminFamily, "Own"), section);
		teach(tutor, session);
		assertThat(code(call(HttpMethod.POST, PLATFORM_GROUPS + "/group-enrolments/" + enrolment + "/refund", adminFamily,
				map("sessionIds", List.of(session), "reasonCode", "GOODWILL"), 409))).isEqualTo("tutoring.own_lesson");
		call(HttpMethod.POST, dispute(enrolment, session), adminFamily, map("reasonCode", "OTHER"), 200);
		assertThat(code(call(HttpMethod.POST, GROUP_DISPUTES + "/" + disputeId(enrolment, session) + "/decision", adminFamily,
				map("outcome", "REFUNDED", "reasonCode", "OTHER"), 409))).isEqualTo("tutoring.own_lesson");
		assertThatThrownBy(() -> this.disputes.refundSessions(as(tutor.id()), enrolment, List.of(session), PlatformRefundReason.GOODWILL))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.code()).isEqualTo("tutoring.own_lesson"));
		assertThat(refunded(enrolment)).isZero();
	}

	@Test
	void aSessionTheTutorMissedOrAFamilyNoLongerPaysForIsNotDisputable() throws Exception {
		Tutor tutor = tutor("gd-missed-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Missed circle", 1, 4, 40_000), 3, 10, 2, null);
		List<UUID> sessions = sessionsOf(section);
		Persona family = adult("gd-missed-family");
		UUID enrolment = enrolled(family, learner(family, "Missed"), section);
		// the first session: nobody came (no room), so it was refunded already
		this.clock.moveTo(startOf(sessions.get(0)).plus(Duration.ofMinutes(80)));
		this.groupJobs.settle();
		assertThat(sessionStatus(sessions.get(0))).isEqualTo("TUTOR_ABSENT");
		assertThat(code(call(HttpMethod.POST, dispute(enrolment, sessions.get(0)), family, map("reasonCode", "TUTOR_ABSENT"), 409)))
			.isEqualTo("tutoring.group_session_not_disputable");
		JsonNode view = call(HttpMethod.GET, ENROLMENTS + "/" + enrolment, family, null, 200);
		assertThat(sessionOf(view, sessions.get(0)).get("refunded").asBoolean()).isTrue();
		assertThat(sessionOf(view, sessions.get(0)).get("canDispute").asBoolean()).isFalse();
		// a cancelled enrolment does not pay for the second session any more
		call(HttpMethod.POST, ENROLMENTS + "/" + enrolment + "/cancel", family, map("reasonCode", "OTHER"), 200);
		teach(tutor, sessions.get(1));
		assertThat(code(call(HttpMethod.POST, dispute(enrolment, sessions.get(1)), family, map("reasonCode", "OTHER"), 409)))
			.isEqualTo("tutoring.group_session_not_disputable");
	}

	@Test
	void reportsAndAnalyticsCountDisputesAndRefundsAfterSettlement() throws Exception {
		Tutor tutor = tutor("gd-count-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Counted circle", 1, 4, 40_000), 3, 10, 2, null);
		List<UUID> sessions = sessionsOf(section);
		Persona family = adult("gd-count-family");
		UUID enrolment = enrolled(family, learner(family, "Counted"), section);
		teach(tutor, sessions.get(0));
		call(HttpMethod.POST, dispute(enrolment, sessions.get(0)), family, map("reasonCode", "OTHER"), 200);
		call(HttpMethod.POST, GROUP_DISPUTES + "/" + disputeId(enrolment, sessions.get(0)) + "/decision", admin("gd-count-ops"),
				map("outcome", "REFUNDED", "reasonCode", "OTHER"), 200);
		teach(tutor, sessions.get(1));
		call(HttpMethod.POST, PLATFORM_GROUPS + "/group-enrolments/" + enrolment + "/refund", admin("gd-count-finance"),
				map("sessionIds", List.of(sessions.get(1)), "reasonCode", "GOODWILL"), 200);
		java.time.LocalDate from = java.time.LocalDate.ofInstant(startOf(sessions.get(0)), java.time.ZoneOffset.UTC).minusDays(1);
		java.time.LocalDate to = java.time.LocalDate.ofInstant(this.clock.instant(), java.time.ZoneOffset.UTC).plusDays(1);
		this.figures.recompute(COUNTRY, from, to);
		try {
			assertThat(count("""
					select coalesce(sum(count), 0) from analytics_marketplace_daily
					 where metric = 'marketplace.disputes.opened' and dimension = 'GROUP_ONLINE' and country_code = ? and day between ? and ?""", COUNTRY, from, to))
				.isGreaterThanOrEqualTo(1);
			assertThat(count("""
					select coalesce(sum(count), 0) from analytics_marketplace_daily
					 where metric = 'marketplace.disputes.refunded' and dimension = 'GROUP_ONLINE' and country_code = ? and day between ? and ?""", COUNTRY, from, to))
				.isGreaterThanOrEqualTo(1);
			assertThat(count("""
					select coalesce(sum(count), 0) from analytics_marketplace_daily
					 where metric = 'marketplace.session_refunds.platform' and country_code = ? and day between ? and ?""", COUNTRY, from, to))
				.isGreaterThanOrEqualTo(1);
			// the stored rows are codes and numbers only
			assertThat(String.join("\n", this.jdbc.queryForList("""
					select metric || ' ' || dimension from analytics_marketplace_daily where metric like 'marketplace.disputes.%' or metric like 'marketplace.session_refunds.%'""",
					String.class))).doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}");
		}
		finally {
			this.jdbc.update("delete from analytics_marketplace_daily where country_code = ? and day between ? and ?", COUNTRY, from, to);
		}
	}

	@Autowired
	com.nemaz.school.analytics.MarketplaceFigures figures;

	@Autowired
	com.nemaz.school.tutoring.application.TutoringRetention retention;

	@Test
	void theNoteOfADecidedGroupDisputeIsErasedAfterTheRetentionPeriodAndExportedToItsAuthorBefore() throws Exception {
		Tutor tutor = tutor("gd-retention-tutor");
		UUID section = publishedSection(tutor, publishedClass(tutor, "Kept circle", 1, 4, 40_000), 3, 10, 1, null);
		UUID session = sessionsOf(section).get(0);
		Persona family = adult("gd-retention-family");
		UUID enrolment = enrolled(family, learner(family, "Kept"), section);
		teach(tutor, session);
		call(HttpMethod.POST, dispute(enrolment, session), family, map("reasonCode", "OTHER", "note", "Kept words for a while"), 200);
		UUID disputeId = disputeId(enrolment, session);
		// the author's export carries their own words
		var hook = this.hooks.stream().filter((h) -> h.module().equals("tutoring")).findFirst().orElseThrow();
		assertThat(this.json.writeValueAsString(hook.export(new com.nemaz.school.governance.DataSubject(family.userId())).data())).contains("Kept words for a while");
		assertThat(this.json.writeValueAsString(hook.export(new com.nemaz.school.governance.DataSubject(tutor.id())).data())).doesNotContain("Kept words");
		call(HttpMethod.POST, GROUP_DISPUTES + "/" + disputeId + "/decision", admin("gd-retention-ops"), map("outcome", "COMPLETED", "reasonCode", "OTHER"), 200);
		this.settings.set("governance.retention.enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
		try {
			this.clock.advance(Duration.ofDays(30));
			this.retention.purgeExpired();
			assertThat(this.jdbc.queryForObject("select note from tutoring_disputes where id = ?", String.class, disputeId)).isEqualTo("Kept words for a while");
			this.clock.advance(Duration.ofDays(366));
			assertThat(this.retention.purgeExpired()).isGreaterThanOrEqualTo(1);
			assertThat(this.jdbc.queryForObject("select note from tutoring_disputes where id = ?", String.class, disputeId)).isNull();
			assertThat(count("select count(*) from tutoring_disputes where id = ? and note_erased_at is not null and outcome = 'COMPLETED'", disputeId)).isEqualTo(1);
		}
		finally {
			this.settings.clear("governance.retention.enabled", com.nemaz.school.tenancy.SettingScope.platform(), this.personas.platformAdmin().userId());
		}
	}

	@Autowired
	List<com.nemaz.school.governance.PersonalDataHook> hooks;

}

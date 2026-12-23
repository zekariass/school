package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.classroom.infrastructure.SimulatedVideoRoomProvider;
import com.nemaz.school.classroom.ClassroomOwnerPolicy;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * M47 group sessions and money out: joining (the people, the first names, the minors rule), settlement per session (the tutor present:
 * each paying enrolment's share is earned net of the commission; absent: each share refunded and the time goes on; a learner's absence
 * refunds nothing), release after the hold, the cancellation rules (the family's, the tutor's, the platform's), the minimum at the
 * enrolment deadline (moved once), governance and the canary.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class GroupSessionsTest extends GroupTestSupport {

	@Autowired
	List<ClassroomOwnerPolicy> policies;

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	SimulatedVideoRoomProvider videoProvider;

	@Autowired
	org.springframework.context.ApplicationEventPublisher publisher;

	@Test
	void aTutorWhoLosesStandingLosesTheirLiveTimesBeforeASessionIsMissed() throws Exception {
		Tutor tutor = tutor("group-standing-tutor");
		UUID children = publishedSection(tutor, publishedClass(tutor, "Phonics", 1, 4, 40_000), 6, 10, 2, null);
		UUID adults = publishedSection(tutor, publishedClass(tutor, "Business English", 1, 4, 40_000, "{ADULT}"), 6, 14, 2, null);
		Persona family = adult("group-standing-family");
		UUID enrolment = enrolled(family, learner(family, "Phonic"), children);
		Persona grownUp = adult("group-standing-adult");
		UUID adultEnrolment = enrolled(grownUp, selfLearner(grownUp), adults);
		boolean strict = count("select count(*) from verification_requirements where country_code = ? and required_for_minors", COUNTRY) > 0;
		if (strict) {
			// the checks for minors are gone: the time for children ends (refunded, the family told once); the adults' time goes on
			this.jdbc.update("update tutor_verification_documents set status = 'REJECTED' where request_id in (select id from tutor_verification_requests where tutor_id = ?)",
					tutor.id());
			this.tx.executeWithoutResult((s) -> this.publisher.publishEvent(new com.nemaz.school.tutors.TutorListingChanged(tutor.id(),
					com.nemaz.school.tutors.TutorListingChanged.Reason.VERIFICATION_CHANGED, true, this.clock.instant())));
			await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(sectionStatus(children)).isEqualTo("CANCELLED"));
			assertThat(this.jdbc.queryForObject("select cancel_reason from tutoring_group_sections where id = ?", String.class, children))
				.isEqualTo("TUTOR_CHECKS_CHANGED");
			assertThat(refunded(enrolment)).isEqualTo(80_000);
			assertThat(sectionStatus(adults)).isEqualTo("MIN_REACHED");
			await().atMost(Duration.ofSeconds(15)).until(() -> notices(family.userId(), "TUTORING_GROUP_SECTION_CANCELLED") == 1);
		}
		// the tutor's file goes back to review: no longer in good standing, every live time ends
		this.jdbc.update("update tutor_profiles set verification_status = 'PENDING_REVIEW' where user_id = ?", tutor.id());
		this.tx.executeWithoutResult((s) -> this.publisher.publishEvent(new com.nemaz.school.tutors.TutorListingChanged(tutor.id(),
				com.nemaz.school.tutors.TutorListingChanged.Reason.VERIFICATION_CHANGED, false, this.clock.instant())));
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(sectionStatus(adults)).isEqualTo("CANCELLED"));
		assertThat(refunded(adultEnrolment)).isEqualTo(80_000);
		assertThat(sectionStatus(children)).isEqualTo("CANCELLED");
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(grownUp.userId(), "TUTORING_GROUP_SECTION_CANCELLED") == 1);
	}

	private ClassroomOwnerPolicy policy() {
		return this.policies.stream().filter((p) -> "GROUP_SESSION".equals(p.ownerType())).findFirst().orElseThrow();
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("tutoring")).findFirst().orElseThrow();
	}

	private Instant startOf(UUID session) {
		return this.jdbc.queryForObject("select starts_at from tutoring_group_sessions where id = ?", java.sql.Timestamp.class, session).toInstant();
	}

	private String sessionStatus(UUID session) {
		return this.jdbc.queryForObject("select status from tutoring_group_sessions where id = ?", String.class, session);
	}

	@Test
	void sessionsAreSettledOneByOneAndTheTutorsAbsenceRefundsOnlyThatSession() throws Exception {
		Tutor tutor = tutor("group-settle-tutor");
		UUID classId = publishedClass(tutor, "Geometry", 1, 4, 40_000);
		UUID section = publishedSection(tutor, classId, 3, 10, 3, null);
		List<UUID> sessions = sessionsOf(section);
		Persona joiner = adult("group-settle-joiner");
		Persona absent = adult("group-settle-absent");
		UUID a = enrolled(joiner, learner(joiner, "Joiner"), section);
		UUID b = enrolled(absent, learner(absent, "Absent"), section);
		Instant first = startOf(sessions.get(0));
		// the rooms are host-centred: a learner seat gets the group preset (the host only), never the one-to-one learner preset
		set("classroom.presets.group_learner_video", "grp_learner_v");
		set("classroom.presets.learner_video", "one_learner_v");
		set("classroom.presets.host_video", "host_v");
		// not before the window; the policy is asked again at every join
		assertThat(joinSession(joiner, sessions.get(0), false).getStatus()).isEqualTo(409);
		this.clock.moveTo(first.minus(Duration.ofMinutes(2)));
		assertThat(this.groupJobs.sections()).isZero();
		assertThat(joinSession(adult("group-settle-stranger"), sessions.get(0), false).getStatus()).isEqualTo(404);
		MockHttpServletResponse host = joinSession(tutor.persona(), sessions.get(0), false);
		assertThat(host.getStatus()).isEqualTo(200);
		assertThat(host.getHeader("Cache-Control")).contains("no-store");
		assertThat(this.json.readTree(host.getContentAsString()).get("role").asString()).isEqualTo("HOST");
		MockHttpServletResponse seat = joinSession(joiner, sessions.get(0), false);
		assertThat(seat.getStatus()).isEqualTo(200);
		assertThat(this.json.readTree(seat.getContentAsString()).get("role").asString()).isEqualTo("LEARNER");
		assertThat(this.jdbc.queryForObject("""
				select s.display_name from classroom_seats s join classroom_rooms r on r.id = s.room_id
				 where r.owner_id = ? and s.role = 'LEARNER'""", String.class, sessions.get(0))).isEqualTo("Joiner");
		String meeting = this.jdbc.queryForObject("select provider_meeting_id from classroom_rooms where owner_type = 'GROUP_SESSION' and owner_id = ?",
				String.class, sessions.get(0));
		assertThat(this.videoProvider.participantsOf(meeting).stream().map(SimulatedVideoRoomProvider.Participant::presetName))
			.containsExactlyInAnyOrder("host_v", "grp_learner_v");
		Instant now = this.clock.instant();
		assertThat(policy().mayJoin(sessions.get(0), joiner.userId(), SeatRole.HOST, now)).isFalse();
		assertThat(policy().mayJoin(sessions.get(0), tutor.id(), SeatRole.LEARNER, now)).isFalse();
		assertThat(policy().mayJoin(UUID.randomUUID(), joiner.userId(), SeatRole.LEARNER, now)).isFalse();
		assertThat(policy().mayJoin(sessions.get(0), absent.userId(), SeatRole.OBSERVER, now)).isTrue();
		// the minors rule: a tutor who lost the checks for minors cannot host a session with a child in it
		this.jdbc.update("update tutor_verification_documents set status = 'REJECTED' where request_id in (select id from tutor_verification_requests where tutor_id = ?)",
				tutor.id());
		boolean strict = count("select count(*) from verification_requirements where country_code = ? and required_for_minors", COUNTRY) > 0;
		if (strict) {
			assertThat(policy().mayJoin(sessions.get(0), tutor.id(), SeatRole.HOST, now)).isFalse();
		}
		this.jdbc.update("update tutor_verification_documents set status = 'ACCEPTED' where request_id in (select id from tutor_verification_requests where tutor_id = ?)",
				tutor.id());
		// the first session starts: RUNNING
		this.clock.moveTo(first.plus(Duration.ofMinutes(1)));
		assertThat(this.groupJobs.sections()).isEqualTo(1);
		assertThat(sectionStatus(section)).isEqualTo("RUNNING");
		presentInSession(sessions.get(0), tutor.id(), first, first.plus(Duration.ofMinutes(55)));
		// settled once the end plus 15 minutes passed and the room was reconciled; the absent learner's family pays all the same
		this.clock.moveTo(first.plus(Duration.ofMinutes(80)));
		assertThat(this.groupJobs.settle()).isZero();
		reconciledSession(sessions.get(0));
		assertThat(this.groupJobs.settle()).isEqualTo(1);
		assertThat(sessionStatus(sessions.get(0))).isEqualTo("COMPLETED");
		for (UUID enrolment : List.of(a, b)) {
			assertThat(groupLedger(enrolment, sessions.get(0), "COMMISSION")).isEqualTo(6_000);
			assertThat(groupLedger(enrolment, sessions.get(0), "EARNING_PENDING")).isEqualTo(34_000);
		}
		assertThat(this.groupJobs.settle()).isZero();
		// the second session: nobody came (no room), so the tutor was absent: each family's share is refunded, the time goes on
		Instant second = startOf(sessions.get(1));
		this.clock.moveTo(second.plus(Duration.ofMinutes(76)));
		// one session settled, and the first session's two earnings released (its hold of three days passed meanwhile)
		assertThat(this.groupJobs.settle()).isEqualTo(3);
		assertThat(groupLedger(a, sessions.get(0), "EARNING_RELEASED")).isEqualTo(34_000);
		assertThat(sessionStatus(sessions.get(1))).isEqualTo("TUTOR_ABSENT");
		assertThat(refunded(a)).isEqualTo(40_000);
		assertThat(refunded(b)).isEqualTo(40_000);
		assertThat(groupLedger(a, sessions.get(1), "EARNING_PENDING")).isZero();
		assertThat(notices(joiner.userId(), "TUTORING_GROUP_SESSION_REFUNDED")).isEqualTo(1);
		assertThat(sectionStatus(section)).isEqualTo("RUNNING");
		// the third: taught; the time and its enrolments are COMPLETED
		Instant third = startOf(sessions.get(2));
		this.clock.moveTo(third.minus(Duration.ofMinutes(1)));
		assertThat(joinSession(tutor.persona(), sessions.get(2), false).getStatus()).isEqualTo(200);
		presentInSession(sessions.get(2), tutor.id(), third, third.plus(Duration.ofMinutes(60)));
		this.clock.moveTo(third.plus(Duration.ofHours(27)));
		assertThat(this.groupJobs.settle()).isEqualTo(1);
		assertThat(sectionStatus(section)).isEqualTo("COMPLETED");
		assertThat(enrolmentStatus(a)).isEqualTo("COMPLETED");
		JsonNode wallet = call(HttpMethod.GET, WALLET, tutor.persona(), null, 200).get("balances").get(0);
		assertThat(wallet.get("pendingMinor").asLong()).isEqualTo(2 * 34_000);
		assertThat(wallet.get("availableMinor").asLong()).isEqualTo(2 * 34_000);
		assertThat(wallet.get("commissionTotalMinor").asLong()).isEqualTo(4 * 6_000);
		// released after the hold, once per enrolment and session, one notice per session
		this.clock.advance(Duration.ofDays(3).plusHours(1));
		assertThat(this.groupJobs.settle()).isEqualTo(2);
		assertThat(this.groupJobs.settle()).isZero();
		assertThat(groupLedger(a, sessions.get(2), "EARNING_RELEASED")).isEqualTo(34_000);
		wallet = call(HttpMethod.GET, WALLET, tutor.persona(), null, 200).get("balances").get(0);
		assertThat(wallet.get("availableMinor").asLong()).isEqualTo(4 * 34_000);
		assertThat(wallet.get("pendingMinor").asLong()).isZero();
		assertThat(notices(tutor.id(), "TUTORING_EARNINGS_RELEASED")).isEqualTo(2);
		// the ledger refuses edits
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("update tutor_wallet_entries set amount_minor = 1 where group_enrolment_id = ?", a))
			.hasMessageContaining("tutor_wallet_entries is append-only");
		// the refunds go through the lessons' finance steps
		Persona finance = admin("group-settle-finance");
		JsonNode refunds = call(HttpMethod.GET, PLATFORM + "/refunds?status=REQUESTED&limit=100", finance, null, 200);
		UUID refund = null;
		for (JsonNode r : refunds.get("items")) {
			if (a.toString().equals(r.path("groupEnrolmentId").asString(""))) {
				refund = id(r);
				assertThat(r.get("groupSessionId").asString()).isEqualTo(sessions.get(1).toString());
			}
		}
		assertThat(refund).isNotNull();
		call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/approve", finance, null, 200);
		call(HttpMethod.POST, PLATFORM + "/refunds/" + refund + "/record", admin("group-settle-finance-2"), map("returnReference", "GRP-1"), 200);
		assertThat(notices(joiner.userId(), "TUTORING_REFUND_RECORDED")).isEqualTo(1);
	}

	@Test
	void cancellingFollowsTheLessonsRuleSessionBySessionAndTheTutorsCancellationRefundsWhatIsLeft() throws Exception {
		Tutor tutor = tutor("group-cancel-tutor");
		UUID classId = publishedClass(tutor, "History", 1, 4, 40_000);
		UUID section = publishedSection(tutor, classId, 4, 10, 3, null);
		List<UUID> sessions = sessionsOf(section);
		Persona early = adult("group-cancel-early");
		Persona later = adult("group-cancel-later");
		Persona stays = adult("group-cancel-stays");
		UUID e1 = enrolled(early, learner(early, "Early"), section);
		UUID e2 = enrolled(later, learner(later, "Later"), section);
		UUID e3 = enrolled(stays, learner(stays, "Stays"), section);
		// a family's reason codes only
		assertThat(code(call(HttpMethod.POST, ENROLMENTS + "/" + e1 + "/cancel", early, map("reasonCode", "SAFETY"), 400))).isEqualTo("tutoring.cancel_reason_invalid");
		// more than a day before the first session: everything comes back
		JsonNode cancelled = call(HttpMethod.POST, ENROLMENTS + "/" + e1 + "/cancel", early, map("reasonCode", "SCHEDULE_CHANGE"), 200);
		assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
		assertThat(cancelled.get("keptSessions").asInt()).isZero();
		assertThat(refunded(e1)).isEqualTo(120_000);
		assertThat(notices(tutor.id(), "TUTORING_GROUP_ENROLMENT_CANCELLED")).isEqualTo(1);
		assertThat(count("select count(*) from tutoring_learner_blocks where source_id = ? and active", e1)).isZero();
		// after the first session started: it stays paid, the later sessions come back (they are a week away)
		this.clock.moveTo(startOf(sessions.get(0)).plus(Duration.ofMinutes(10)));
		JsonNode partly = call(HttpMethod.POST, ENROLMENTS + "/" + e2 + "/cancel", later, map("reasonCode", "NO_LONGER_NEEDED"), 200);
		assertThat(partly.get("keptSessions").asInt()).isEqualTo(1);
		assertThat(refunded(e2)).isEqualTo(80_000);
		// the tutor cancels the rest: the sessions not started are cancelled and refunded, counted on the tutor
		assertThat(code(call(HttpMethod.POST, TEACHING + "/group-sections/" + section + "/cancel", tutor.persona(), map("reasonCode", "SAFETY"), 400)))
			.isEqualTo("tutoring.cancel_reason_invalid");
		JsonNode byTutor = call(HttpMethod.POST, TEACHING + "/group-sections/" + section + "/cancel", tutor.persona(), map("reasonCode", "TUTOR_UNAVAILABLE"), 200);
		assertThat(byTutor.get("status").asString()).isEqualTo("CANCELLED");
		assertThat(byTutor.get("cancellation").get("byRole").asString()).isEqualTo("TUTOR");
		assertThat(sessionStatus(sessions.get(1))).isEqualTo("CANCELLED");
		assertThat(sessionStatus(sessions.get(0))).isEqualTo("SCHEDULED");
		assertThat(refunded(e3)).isEqualTo(80_000);
		assertThat(this.jdbc.queryForObject("select kept_sessions from tutoring_group_enrolments where id = ?", Integer.class, e3)).isEqualTo(1);
		assertThat(notices(stays.userId(), "TUTORING_GROUP_SECTION_CANCELLED")).isEqualTo(1);
		assertThat(notices(tutor.id(), "TUTORING_GROUP_SECTION_CANCELLED")).isZero();
		assertThat(count("select count(*) from tutor_time_blocks where source_id in (?, ?) and active", sessions.get(1), sessions.get(2))).isZero();
		// the session that had started is still settled from the tutor's presence (nobody joined: refunded to the two who kept it)
		this.clock.moveTo(startOf(sessions.get(0)).plus(Duration.ofMinutes(80)));
		assertThat(this.groupJobs.settle()).isEqualTo(1);
		assertThat(refunded(e2)).isEqualTo(120_000);
		assertThat(refunded(e3)).isEqualTo(120_000);
		assertThat(refunded(e1)).isEqualTo(120_000);
		// nothing more to cancel
		assertThat(code(call(HttpMethod.POST, TEACHING + "/group-sections/" + section + "/cancel", tutor.persona(), map("reasonCode", "OTHER"), 409)))
			.isEqualTo("tutoring.invalid_state");
	}

	@Test
	void belowTheMinimumAtTheDeadlineTheTimeIsCancelledUnlessMoreJoinTheTutorMayMoveTheDeadlineOnce() throws Exception {
		Tutor tutor = tutor("group-minimum-tutor");
		UUID classId = publishedClass(tutor, "Literature", 2, 4, 40_000);
		// every instant taken before the clock moves (at() reads the clock)
		Instant deadline = at(3, 10);
		Instant afterFirstSession = at(9, 10);
		Instant newDeadline = at(5, 10);
		Instant later = at(6, 10);
		Instant afterNewDeadline = at(5, 11);
		UUID section = publishedSection(tutor, classId, 8, 10, 2, deadline);
		Persona family = adult("group-minimum-family");
		UUID enrolment = enrolled(family, learner(family, "Alone"), section);
		assertThat(sectionStatus(section)).isEqualTo("OPEN");
		// a day before the deadline, the tutor is told once
		this.clock.moveTo(deadline.minus(Duration.ofHours(23)));
		this.groupJobs.sections();
		this.groupJobs.sections();
		assertThat(notices(tutor.id(), "TUTORING_GROUP_BELOW_MINIMUM")).isEqualTo(1);
		// the deadline moves once, later, never after the first session
		String path = TEACHING + "/group-sections/" + section;
		assertThat(code(call(HttpMethod.PATCH, path, tutor.persona(), map("enrolmentDeadline", afterFirstSession.toString()), 409)))
			.isEqualTo("tutoring.group_deadline_not_movable");
		JsonNode moved = call(HttpMethod.PATCH, path, tutor.persona(), map("enrolmentDeadline", newDeadline.toString()), 200);
		assertThat(moved.get("deadlineMovable").asBoolean()).isFalse();
		assertThat(code(call(HttpMethod.PATCH, path, tutor.persona(), map("enrolmentDeadline", later.toString()), 409)))
			.isEqualTo("tutoring.group_deadline_not_movable");
		// the old deadline passes: nothing happens
		this.clock.moveTo(deadline.plus(Duration.ofHours(1)));
		this.groupJobs.sections();
		assertThat(sectionStatus(section)).isEqualTo("OPEN");
		// the new one passes, still below the minimum: cancelled, refunded in full, families and tutor told, the tutor's time freed
		this.clock.moveTo(afterNewDeadline);
		this.groupJobs.sections();
		assertThat(sectionStatus(section)).isEqualTo("CANCELLED");
		assertThat(this.jdbc.queryForObject("select cancel_reason from tutoring_group_sections where id = ?", String.class, section)).isEqualTo("MIN_NOT_REACHED");
		assertThat(enrolmentStatus(enrolment)).isEqualTo("CANCELLED");
		assertThat(refunded(enrolment)).isEqualTo(80_000);
		assertThat(notices(family.userId(), "TUTORING_GROUP_SECTION_CANCELLED")).isEqualTo(1);
		assertThat(notices(tutor.id(), "TUTORING_GROUP_SECTION_CANCELLED")).isEqualTo(1);
		assertThat(count("select count(*) from tutor_time_blocks where tutor_id = ? and source_type = 'GROUP_SESSION' and active", tutor.id())).isZero();
		// no new enrolment after the deadline
		Persona late = adult("group-minimum-late");
		assertThat(enrol(late, learner(late, "Late"), section, 409).path("code").asString()).isEqualTo("tutoring.enrolment_closed");
	}

	@Test
	void theExportListsTheFamilysEnrolmentsAndTheErasureKeepsTheMoneyRows() throws Exception {
		Tutor tutor = tutor("group-erase-tutor");
		UUID classId = publishedClass(tutor, "Music theory", 1, 4, 40_000);
		UUID section = publishedSection(tutor, classId, 5, 15, 2, null);
		Persona family = adult("group-erase-family");
		Persona other = adult("group-erase-other");
		UUID enrolment = enrolled(family, learner(family, "Erased"), section);
		enrolled(other, learner(other, "Neighbour"), section);
		String export = this.json.writeValueAsString(hook().export(new com.nemaz.school.governance.DataSubject(family.userId())).data());
		assertThat(export).contains(enrolment.toString(), "groupEnrolments").doesNotContain("Neighbour", other.userId().toString());
		String tutorExport = this.json.writeValueAsString(hook().export(new com.nemaz.school.governance.DataSubject(tutor.id())).data());
		assertThat(tutorExport).contains("Music theory", "groupSectionsTaught").doesNotContain("Erased", family.userId().toString());
		ErasureResult result = this.tx.execute((s) -> hook().erase(new ErasureContext(Ids.newId(), family.userId(), family.userId(), Set.of())));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(enrolmentStatus(enrolment)).isEqualTo("CANCELLED");
		assertThat(refunded(enrolment)).isEqualTo(80_000);
		assertThat(count("select count(*) from tutoring_group_enrolments where booked_by = ?", family.userId())).isZero();
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(tutor.id(), "TUTORING_GROUP_ENROLMENT_CANCELLED") == 1);
		// the tutor's erasure: the weekly time is cancelled (the other family refunded), the class's words go, the money rows stay
		ErasureResult tutorResult = this.tx.execute((s) -> hook().erase(new ErasureContext(Ids.newId(), tutor.id(), tutor.id(), Set.of())));
		assertThat(tutorResult.retained()).contains(RetainedReason.LEGAL_RECORD);
		assertThat(sectionStatus(section)).isEqualTo("CANCELLED");
		assertThat(this.jdbc.queryForObject("select title from tutoring_group_classes where id = ?", String.class, classId)).isNull();
		await().atMost(Duration.ofSeconds(15)).until(() -> notices(other.userId(), "TUTORING_GROUP_ENROLMENT_CANCELLED") == 1);
	}

	private static final String CANARY = "CANARYGROUP";

	@Test
	void aLearnersFirstNameAndAClassTitleStayInTheirOwnRows(CapturedOutput output) throws Exception {
		Tutor tutor = tutor("group-canary-tutor");
		UUID classId = publishedClass(tutor, CANARY + " class", 1, 4, 40_000);
		UUID section = publishedSection(tutor, classId, 3, 16, 2, null);
		Persona family = adult("group-canary-family");
		UUID learner = learner(family, CANARY + "Child");
		var response = this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(ENROLMENTS)
			.with(family.bearer())
			.header("Idempotency-Key", UUID.randomUUID().toString())
			.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(map("learnerId", learner, "sectionId", section)))).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(201);
		UUID enrolment = id(this.json.readTree(response.getContentAsString()));
		payEnrolment(family, enrolment, "CONFIRMED");
		List<UUID> sessions = sessionsOf(section);
		this.clock.moveTo(startOf(sessions.get(0)).minus(Duration.ofMinutes(2)));
		joinSession(tutor.persona(), sessions.get(0), false);
		joinSession(family, sessions.get(0), false);
		call(HttpMethod.GET, TEACHING + "/group-sections/" + section, tutor.persona(), null, 200);
		call(HttpMethod.GET, ENROLMENTS, family, null, 200);
		call(HttpMethod.GET, PLATFORM_GROUPS + "/group-sections/" + section, admin("group-canary-ops"), null, 200);
		this.clock.moveTo(startOf(sessions.get(0)).plus(Duration.ofHours(30)));
		this.groupJobs.settle();
		this.clock.moveTo(startOf(sessions.get(1)).minus(Duration.ofDays(3)));
		call(HttpMethod.POST, ENROLMENTS + "/" + enrolment + "/cancel", family, map("reasonCode", "OTHER"), 200);
		await().atMost(Duration.ofSeconds(15))
			.until(() -> count("select count(*) from event_publication where completion_date is null and serialized_event like ?", "%" + enrolment + "%") == 0);
		List<String> audit = this.jdbc.queryForList(
				"select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where action like 'tutoring.%' or action like 'classroom.%'", String.class);
		assertThat(audit).isNotEmpty();
		assertThat(String.join("\n", audit)).doesNotContain(CANARY);
		assertThat(String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication", String.class))).doesNotContain(CANARY);
		for (UUID person : new UUID[] { family.userId(), tutor.id() }) {
			assertThat(String.join("\n", this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where user_id = ?",
					String.class, person))).doesNotContain(CANARY, "80000", "80,000", "40000");
		}
		assertThat(String.join("\n", this.jdbc.queryForList("select coalesce(response_body::text, '') from idempotency_keys where user_id = ?", String.class,
				family.userId()))).doesNotContain(CANARY);
		assertThat(output.getAll()).doesNotContain(CANARY);
	}

}

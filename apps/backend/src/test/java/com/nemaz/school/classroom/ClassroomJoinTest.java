package com.nemaz.school.classroom;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.classroom.domain.WebhookNotice;
import com.nemaz.school.classroom.domain.WebhookNotice.Type;
import com.nemaz.school.classroom.infrastructure.SimulatedVideoRoomProvider;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.support.FakeClassroomOwner;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The join of M45 through the test owner (the classroom's only caller until M46): the owner's policy is asked again, the join
 * window, the room and seat created lazily and once, the token minted per join and kept nowhere, revocation and end, presence and
 * usage, the nightly reconciliation, retention and the settings guard.
 */
@IntegrationTest
class ClassroomJoinTest extends ClassroomTestSupport {

	@Test
	void theJoinWindowOpensBeforeTheLessonAndClosesAtItsEnd() throws Exception {
		Persona tutor = person("window-tutor");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		Instant start = now().plus(Duration.ofHours(1));
		Instant end = start.plus(Duration.ofMinutes(45));
		// an hour early: refused, and nothing is created at the provider
		MvcResult early = joinCall(tutor, lesson, SeatRole.HOST, "Tutor", MediaFormat.VIDEO, start, end);
		assertThat(early.getResponse().getStatus()).isEqualTo(409);
		assertThat(problemCode(early)).isEqualTo("classroom.join_not_open");
		assertThat(count("select count(*) from classroom_rooms where owner_id = ?", lesson)).isZero();
		// eleven minutes before: still too early (joining opens ten minutes before)
		this.clock.advance(Duration.ofMinutes(49));
		assertThat(joinStatus(tutor, lesson, SeatRole.HOST, start, end)).isEqualTo(409);
		// ten minutes before: open
		this.clock.advance(Duration.ofMinutes(1));
		JsonNode ticket = join(tutor, lesson, SeatRole.HOST, "Tutor", start, end);
		assertThat(ticket.get("token").asString()).isNotBlank();
		assertThat(Instant.parse(ticket.get("expiresAt").asString())).isEqualTo(end.plus(Duration.ofMinutes(15)));
		assertThat(ticket.get("provider").asString()).isEqualTo(SimulatedVideoRoomProvider.CODE);
		assertThat(ticket.get("roomRef").asString()).isEqualTo(roomOf(lesson).toString());
		// inside the lesson, seconds before its end: open (the test clock keeps running, so not exactly at the end)
		this.clock.moveTo(end.minusSeconds(5));
		assertThat(joinStatus(tutor, lesson, SeatRole.HOST, start, end)).isEqualTo(200);
		// after the end: closed
		this.clock.moveTo(end.plusSeconds(1));
		MvcResult late = joinCall(tutor, lesson, SeatRole.HOST, "Tutor", MediaFormat.VIDEO, start, end);
		assertThat(late.getResponse().getStatus()).isEqualTo(409);
		assertThat(problemCode(late)).isEqualTo("classroom.join_closed");
		// the provider was asked for a token exactly twice, each with the lesson's expiry, never more than the lesson plus 15 minutes
		List<SimulatedVideoRoomProvider.Participant> issued = this.provider.participantsOf(meetingOf(lesson));
		assertThat(issued).hasSize(2);
		assertThat(issued).allSatisfy((p) -> assertThat(p.expiresOn()).isEqualTo(end.plus(Duration.ofMinutes(15))));
	}

	@Test
	void theOwnersPolicyIsAskedAgainAndAPersonItRefusesGetsNotFound() throws Exception {
		Persona tutor = person("policy-tutor");
		Persona stranger = person("policy-stranger");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		Instant start = now();
		Instant end = start.plus(Duration.ofMinutes(30));
		int asked = this.owner.asked();
		MvcResult refused = joinCall(stranger, lesson, SeatRole.HOST, "Stranger", MediaFormat.VIDEO, start, end);
		assertThat(refused.getResponse().getStatus()).isEqualTo(404);
		assertThat(problemCode(refused)).isEqualTo("classroom.not_found");
		assertThat(this.owner.asked()).isGreaterThan(asked);
		// another role than the one the owner allows: refused too
		assertThat(joinStatus(tutor, lesson, SeatRole.OBSERVER, start, end)).isEqualTo(404);
		// an unknown owner type is refused before anything else
		assertThatThrownBy(() -> this.classroom.join("NO_SUCH_OWNER", lesson,
				new JoinRequest(SeatRole.HOST, tutor.userId(), "Tutor", MediaFormat.VIDEO, start, end)))
			.isInstanceOf(ApiException.class)
			.hasMessageContaining("classroom.not_found");
		// the owner withdraws the person: the next join is refused although the seat exists
		assertThat(joinStatus(tutor, lesson, SeatRole.HOST, start, end)).isEqualTo(200);
		this.owner.deny(lesson, tutor.userId(), SeatRole.HOST);
		assertThat(joinStatus(tutor, lesson, SeatRole.HOST, start, end)).isEqualTo(404);
		assertThat(count("select count(*) from classroom_rooms where owner_id = ?", lesson)).isEqualTo(1);
	}

	@Test
	void oneRoomAndOneSeatPerPersonAndRoleAndATokenPerJoinThatIsNeverStored() throws Exception {
		Persona tutor = person("seat-tutor");
		Persona parent = person("seat-parent");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		this.owner.allow(lesson, parent.userId(), SeatRole.LEARNER);
		this.owner.allow(lesson, parent.userId(), SeatRole.OBSERVER);
		Instant start = now();
		Instant end = start.plus(Duration.ofMinutes(60));
		int creates = this.provider.creates();
		MvcResult first = joinCall(parent, lesson, SeatRole.LEARNER, "Selam", MediaFormat.VIDEO, start, end);
		assertThat(first.getResponse().getStatus()).isEqualTo(200);
		assertThat(first.getResponse().getHeader("Cache-Control")).contains("no-store");
		String token1 = this.json.readTree(first.getResponse().getContentAsString()).get("token").asString();
		String token2 = join(parent, lesson, SeatRole.LEARNER, "Selam", start, end).get("token").asString();
		join(tutor, lesson, SeatRole.HOST, "Tutor", start, end);
		join(parent, lesson, SeatRole.OBSERVER, "Parent", start, end);
		assertThat(token1).isNotEqualTo(token2);
		assertThat(this.provider.creates()).isEqualTo(creates + 1);
		UUID room = roomOf(lesson);
		assertThat(count("select count(*) from classroom_seats where room_id = ?", room)).isEqualTo(3);
		assertThat(count("select joins from classroom_seats where room_id = ? and role = 'LEARNER'", room)).isEqualTo(2);
		assertThat(count("select cardinality(provider_participant_ids) from classroom_seats where room_id = ? and role = 'LEARNER'", room))
			.isEqualTo(2);
		// the provider got our random seat reference and the first name, never the user id
		String ref = seatRef(lesson, parent.userId(), SeatRole.LEARNER);
		assertThat(ref).matches("^[A-Za-z0-9_-]{43}$").doesNotContain(parent.userId().toString());
		assertThat(this.provider.participantsOf(meetingOf(lesson))).extracting(SimulatedVideoRoomProvider.Participant::customParticipantId)
			.contains(ref)
			.noneMatch((id) -> id.contains(parent.userId().toString()) || id.contains(tutor.userId().toString()));
		// no token anywhere in the database
		for (String token : List.of(token1, token2)) {
			assertThat(count("select count(*) from classroom_seats s where cast(s as text) like ?", "%" + token + "%")).isZero();
			assertThat(count("select count(*) from classroom_rooms r where cast(r as text) like ?", "%" + token + "%")).isZero();
			assertThat(count("select count(*) from audit_logs where cast(metadata as text) like ?", "%" + token + "%")).isZero();
		}
		// every join is audited with ids only
		assertThat(count("select count(*) from audit_logs where action = 'classroom.join' and target_id = ?", room)).isEqualTo(4);
		assertThat(count("select count(*) from audit_logs where action = 'classroom.join' and target_id = ? and cast(metadata as text) like '%Selam%'",
				room)).isZero();
	}

	@Test
	void concurrentFirstJoinsCreateOneRoom() throws Exception {
		Persona tutor = person("race-tutor");
		Persona parent = person("race-parent");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		this.owner.allow(lesson, parent.userId(), SeatRole.LEARNER);
		Instant start = now();
		Instant end = start.plus(Duration.ofMinutes(30));
		var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
		try {
			var a = pool.submit(() -> this.classroom.join(FakeClassroomOwner.TYPE, lesson,
					new JoinRequest(SeatRole.HOST, tutor.userId(), "Tutor", MediaFormat.VIDEO, start, end)));
			var b = pool.submit(() -> this.classroom.join(FakeClassroomOwner.TYPE, lesson,
					new JoinRequest(SeatRole.LEARNER, parent.userId(), "Selam", MediaFormat.VIDEO, start, end)));
			assertThat(a.get().roomRef()).isEqualTo(b.get().roomRef());
		}
		finally {
			pool.shutdown();
		}
		assertThat(count("select count(*) from classroom_rooms where owner_id = ?", lesson)).isEqualTo(1);
		assertThat(this.provider.participantsOf(meetingOf(lesson))).hasSize(2);
	}

	@Test
	void requestsThatAreNotValidAndAMediaMismatchAreRefused() throws Exception {
		Persona tutor = person("invalid-tutor");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		Instant start = now();
		Instant end = start.plus(Duration.ofMinutes(30));
		for (String name : new String[] { "", "   ", "x".repeat(41), "Abebe‮", "Ab\nebe" }) {
			MvcResult result = joinCall(tutor, lesson, SeatRole.HOST, name, MediaFormat.VIDEO, start, end);
			assertThat(result.getResponse().getStatus()).as(name).isEqualTo(400);
			assertThat(problemCode(result)).isEqualTo("classroom.invalid_request");
		}
		// a window that ends before it starts, or longer than a school day
		assertThat(joinStatus(tutor, lesson, SeatRole.HOST, end, start)).isEqualTo(400);
		assertThat(joinStatus(tutor, lesson, SeatRole.HOST, start, start.plus(Duration.ofHours(9)))).isEqualTo(400);
		assertThat(joinStatus(tutor, lesson, SeatRole.HOST, start, end)).isEqualTo(200);
		MvcResult audio = joinCall(tutor, lesson, SeatRole.HOST, "Tutor", MediaFormat.AUDIO, start, end);
		assertThat(audio.getResponse().getStatus()).isEqualTo(409);
		assertThat(problemCode(audio)).isEqualTo("classroom.media_mismatch");
	}

	@Test
	void aProviderOutageIsA503AndLeavesNoRoomAndNoTokenBehind() throws Exception {
		Persona tutor = person("outage-tutor");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		Instant start = now();
		Instant end = start.plus(Duration.ofMinutes(30));
		this.provider.outage(true);
		MvcResult result = joinCall(tutor, lesson, SeatRole.HOST, "Tutor", MediaFormat.VIDEO, start, end);
		assertThat(result.getResponse().getStatus()).isEqualTo(503);
		assertThat(problemCode(result)).isEqualTo("classroom.provider_unavailable");
		assertThat(result.getResponse().getHeader("Retry-After")).isNotBlank();
		assertThat(count("select count(*) from classroom_rooms where owner_id = ?", lesson)).isZero();
		this.provider.outage(false);
		assertThat(joinStatus(tutor, lesson, SeatRole.HOST, start, end)).isEqualTo(200);
	}

	@Test
	void revokeAllAndEndCloseTheRoomForGoodAndEndItAtTheProvider() throws Exception {
		Persona tutor = person("revoke-tutor");
		Persona parent = person("revoke-parent");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		this.owner.allow(lesson, parent.userId(), SeatRole.LEARNER);
		Instant start = now();
		Instant end = start.plus(Duration.ofMinutes(30));
		join(tutor, lesson, SeatRole.HOST, "Tutor", start, end);
		join(parent, lesson, SeatRole.LEARNER, "Selam", start, end);
		String meeting = meetingOf(lesson);
		this.classroom.revokeAll(FakeClassroomOwner.TYPE, lesson);
		assertThat(this.provider.kicked(meeting)).isTrue();
		assertThat(this.provider.disabled(meeting)).isTrue();
		UUID room = roomOf(lesson);
		assertThat(this.jdbc.queryForObject("select status from classroom_rooms where id = ?", String.class, room)).isEqualTo("REVOKED");
		assertThat(count("select count(*) from classroom_seats where room_id = ? and revoked_at is null", room)).isZero();
		assertThat(count("select count(*) from classroom_rooms where id = ? and provider_closed_at is not null", room)).isEqualTo(1);
		MvcResult again = joinCall(parent, lesson, SeatRole.LEARNER, "Selam", MediaFormat.VIDEO, start, end);
		assertThat(again.getResponse().getStatus()).isEqualTo(409);
		assertThat(problemCode(again)).isEqualTo("classroom.closed");
		// idempotent; and nothing happens for an owner object without a room
		this.classroom.revokeAll(FakeClassroomOwner.TYPE, lesson);
		this.classroom.end(FakeClassroomOwner.TYPE, lesson);
		assertThat(this.jdbc.queryForObject("select status from classroom_rooms where id = ?", String.class, room)).isEqualTo("REVOKED");
		this.classroom.revokeAll(FakeClassroomOwner.TYPE, UUID.randomUUID());
		assertThat(count("select count(*) from audit_logs where action = 'classroom.revoke' and target_id = ?", room)).isEqualTo(1);

		// end: the provider is down, so the end is retried by the nightly job
		UUID second = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		join(tutor, second, SeatRole.HOST, "Tutor", start, end);
		this.provider.outage(true);
		this.classroom.end(FakeClassroomOwner.TYPE, second);
		this.provider.outage(false);
		UUID secondRoom = roomOf(second);
		assertThat(this.jdbc.queryForObject("select status from classroom_rooms where id = ?", String.class, secondRoom)).isEqualTo("CLOSED");
		assertThat(count("select count(*) from classroom_rooms where id = ? and provider_closed_at is null", secondRoom)).isEqualTo(1);
		assertThat(joinStatus(tutor, second, SeatRole.HOST, start, end)).isEqualTo(409);
		this.reconciliation.reconcile();
		assertThat(this.provider.kicked(meetingOf(second))).isTrue();
		assertThat(count("select count(*) from classroom_rooms where id = ? and provider_closed_at is not null", secondRoom)).isEqualTo(1);
	}

	@Test
	void somebodyWhoAppearsInARoomTheOwnerEndedIsRemovedAgain() throws Exception {
		Persona tutor = person("rekick-tutor");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		Instant start = now();
		join(tutor, lesson, SeatRole.HOST, "Tutor", start, start.plusSeconds(1800));
		this.classroom.end(FakeClassroomOwner.TYPE, lesson);
		String meeting = meetingOf(lesson);
		assertThat(this.provider.kicks(meeting)).isEqualTo(1);
		// a token issued before the end is used: the presence is recorded (for the records) and the room is ended again
		apply(Type.PARTICIPANT_JOINED, meeting, "s-rekick", seatRef(lesson, tutor.userId(), SeatRole.HOST), "peer-late",
				start.plusSeconds(60), null, null, null);
		assertThat(this.provider.kicks(meeting)).isEqualTo(2);
		assertThat(count("select count(*) from classroom_presence p join classroom_seats s on s.id = p.seat_id where s.room_id = ?",
				roomOf(lesson))).isEqualTo(1);
	}

	@Test
	void presenceGivesAttendanceAndUsageAndTheMeetingEndClosesOpenIntervals() throws Exception {
		Persona tutor = person("presence-tutor");
		Persona parent = person("presence-parent");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		this.owner.allow(lesson, parent.userId(), SeatRole.LEARNER);
		Instant start = now();
		Instant end = start.plus(Duration.ofMinutes(60));
		join(tutor, lesson, SeatRole.HOST, "Tutor", start, end);
		join(parent, lesson, SeatRole.LEARNER, "Selam", start, end);
		String meeting = meetingOf(lesson);
		String hostRef = seatRef(lesson, tutor.userId(), SeatRole.HOST);
		String learnerRef = seatRef(lesson, parent.userId(), SeatRole.LEARNER);
		String session = "session-" + UUID.randomUUID();
		apply(Type.MEETING_STARTED, meeting, session, null, null, null, null, start, null);
		apply(Type.PARTICIPANT_JOINED, meeting, session, hostRef, "peer-h1", start, null, null, null);
		apply(Type.PARTICIPANT_JOINED, meeting, session, learnerRef, "peer-l1", start.plusSeconds(60), null, null, null);
		// the learner drops out after 10 minutes and comes back on another device
		apply(Type.PARTICIPANT_LEFT, meeting, session, learnerRef, "peer-l1", start.plusSeconds(60), start.plusSeconds(660), null, null);
		apply(Type.PARTICIPANT_JOINED, meeting, session, learnerRef, "peer-l2", start.plusSeconds(600), null, null, null);
		this.clock.moveTo(start.plusSeconds(1200));
		List<SeatAttendance> live = this.classroom.attendance(FakeClassroomOwner.TYPE, lesson);
		SeatAttendance learner = live.stream().filter((s) -> s.role() == SeatRole.LEARNER).findFirst().orElseThrow();
		assertThat(learner.present()).isTrue();
		// 60..660 and 600..now(1200): the union is 60..1200
		assertThat(learner.seconds()).isEqualTo(1140);
		assertThat(this.events.of(ClassroomParticipantJoined.class).stream().filter((e) -> e.ownerId().equals(lesson))).hasSize(3);
		// the session ends at 30 minutes: open intervals are closed there, usage is computed and the owner is told
		apply(Type.MEETING_ENDED, meeting, session, null, null, null, null, start, start.plusSeconds(1800));
		List<SeatAttendance> after = this.classroom.attendance(FakeClassroomOwner.TYPE, lesson);
		assertThat(after.stream().filter((s) -> s.role() == SeatRole.HOST).findFirst().orElseThrow().seconds()).isEqualTo(1800);
		assertThat(after.stream().filter((s) -> s.role() == SeatRole.LEARNER).findFirst().orElseThrow().seconds()).isEqualTo(1740);
		UUID room = roomOf(lesson);
		assertThat(this.jdbc.queryForObject("select status from classroom_rooms where id = ?", String.class, room)).isEqualTo("ENDED");
		assertThat(this.jdbc.queryForObject("select sum(video_seconds) from classroom_usage where room_id = ?", Long.class, room))
			.isEqualTo(3540L);
		assertThat(this.events.of(ClassroomMeetingEnded.class).stream().filter((e) -> e.ownerId().equals(lesson))).hasSize(1);
		// a later join in the window starts a new session: the room is OPEN again
		join(parent, lesson, SeatRole.LEARNER, "Selam", start, end);
		assertThat(this.jdbc.queryForObject("select status from classroom_rooms where id = ?", String.class, room)).isEqualTo("OPEN");
	}

	@Test
	void theCostIsEstimatedFromTheRatesWhenTheyExistAndCountsZeroUntilThen() throws Exception {
		Persona tutor = person("cost-tutor");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		Instant start = now();
		join(tutor, lesson, SeatRole.HOST, "Tutor", start, start.plus(Duration.ofMinutes(30)));
		String meeting = meetingOf(lesson);
		String session = "session-" + UUID.randomUUID();
		apply(Type.PARTICIPANT_LEFT, meeting, session, seatRef(lesson, tutor.userId(), SeatRole.HOST), "peer-c1", start,
				start.plusSeconds(90), null, null);
		boolean defined = count("select count(*) from setting_definitions where key = 'classroom.cost.video_per_minute_micro_usd'") > 0;
		if (!defined) {
			// the tutoring lane (M44) has not defined the rate: zero, never an error
			apply(Type.MEETING_ENDED, meeting, session, null, null, null, null, start, start.plusSeconds(100));
			assertThat(this.jdbc.queryForObject("select estimated_cost_micro_usd from classroom_usage where room_id = ?", Long.class,
					roomOf(lesson))).isZero();
			this.jdbc.update("""
					insert into setting_definitions (key, module, value_schema, default_value, allowed_scopes, description)
					values ('classroom.cost.video_per_minute_micro_usd', 'classroom', '{"type": "integer", "minimum": 0}', '2000',
					        array['PLATFORM'], 'test')""");
		}
		try {
			platformSetting("classroom.cost.video_per_minute_micro_usd", 2000);
			apply(Type.MEETING_ENDED, meeting, session, null, null, null, null, start, start.plusSeconds(110));
			// 90 seconds at $0.002 a minute = $0.003 = 3000 micro-USD
			assertThat(this.jdbc.queryForObject("select estimated_cost_micro_usd from classroom_usage where room_id = ?", Long.class,
					roomOf(lesson))).isEqualTo(3000L);
		}
		finally {
			clearPlatformSetting("classroom.cost.video_per_minute_micro_usd");
			if (!defined) {
				this.jdbc.update("delete from setting_definitions where key = 'classroom.cost.video_per_minute_micro_usd'");
			}
		}
	}

	@Test
	void theNightlyReconciliationFillsMissedNoticesFromTheSessionReport() throws Exception {
		Persona tutor = person("reconcile-tutor");
		Persona parent = person("reconcile-parent");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		this.owner.allow(lesson, parent.userId(), SeatRole.LEARNER);
		Instant start = now();
		join(tutor, lesson, SeatRole.HOST, "Tutor", start, start.plus(Duration.ofMinutes(30)));
		join(parent, lesson, SeatRole.LEARNER, "Selam", start, start.plus(Duration.ofMinutes(30)));
		String meeting = meetingOf(lesson);
		String session = "session-" + UUID.randomUUID();
		// the provider told us about the tutor, but every notice about the learner was lost
		apply(Type.PARTICIPANT_LEFT, meeting, session, seatRef(lesson, tutor.userId(), SeatRole.HOST), "peer-r1", start,
				start.plusSeconds(1500), null, null);
		apply(Type.MEETING_ENDED, meeting, session, null, null, null, null, start, start.plusSeconds(1500));
		String learnerParticipant = this.jdbc.queryForObject("""
				select provider_participant_id from classroom_seats s join classroom_rooms r on r.id = s.room_id
				where r.owner_id = ? and s.role = 'LEARNER'""", String.class, lesson);
		String hostParticipant = this.jdbc.queryForObject("""
				select provider_participant_id from classroom_seats s join classroom_rooms r on r.id = s.room_id
				where r.owner_id = ? and s.role = 'HOST'""", String.class, lesson);
		this.provider.report(session, learnerParticipant, new com.nemaz.school.classroom.domain.VideoRoomProvider.ParticipantReport(
				seatRef(lesson, parent.userId(), SeatRole.LEARNER), start.plusSeconds(120), start.plusSeconds(1320), 20.0));
		this.provider.report(session, hostParticipant, new com.nemaz.school.classroom.domain.VideoRoomProvider.ParticipantReport(
				seatRef(lesson, tutor.userId(), SeatRole.HOST), start, start.plusSeconds(1500), 25.0));
		this.clock.advance(Duration.ofHours(1));
		assertThat(this.reconciliation.reconcile()).isGreaterThanOrEqualTo(1);
		UUID room = roomOf(lesson);
		// a REPORT row only where no notice covered the time (the learner), none for the tutor
		assertThat(count("""
				select count(*) from classroom_presence p join classroom_seats s on s.id = p.seat_id
				where s.room_id = ? and p.source = 'REPORT'""", room)).isEqualTo(1);
		assertThat(count("select count(*) from classroom_usage where room_id = ? and reconciled", room)).isEqualTo(2);
		SeatAttendance learner = this.classroom.attendance(FakeClassroomOwner.TYPE, lesson)
			.stream()
			.filter((s) -> s.role() == SeatRole.LEARNER)
			.findFirst()
			.orElseThrow();
		assertThat(learner.present()).isTrue();
		assertThat(learner.seconds()).isEqualTo(1200);
		// once only
		this.reconciliation.reconcile();
		assertThat(count("""
				select count(*) from classroom_presence p join classroom_seats s on s.id = p.seat_id
				where s.room_id = ? and p.source = 'REPORT'""", room)).isEqualTo(1);
	}

	@Test
	void retentionClearsNamesThenRemovesOldRoomsThroughTheHatch() throws Exception {
		Persona tutor = person("retention-tutor");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		Instant start = now();
		join(tutor, lesson, SeatRole.HOST, "Tutor", start, start.plus(Duration.ofMinutes(30)));
		String meeting = meetingOf(lesson);
		apply(Type.PARTICIPANT_LEFT, meeting, "s-ret", seatRef(lesson, tutor.userId(), SeatRole.HOST), "peer-x", start,
				start.plusSeconds(60), null, null);
		UUID room = roomOf(lesson);
		this.clock.advance(Duration.ofDays(31));
		this.retention.purgeExpired();
		assertThat(count("select count(*) from classroom_seats where room_id = ? and display_name is not null", room)).isZero();
		assertThat(count("select count(*) from classroom_rooms where id = ?", room)).isEqualTo(1);
		this.clock.advance(Duration.ofDays(400));
		this.retention.purgeExpired();
		assertThat(count("select count(*) from classroom_rooms where id = ?", room)).isZero();
		assertThat(count("select count(*) from classroom_seats where room_id = ?", room)).isZero();
	}

	@Test
	void theSettingsGuardKeepsTheWhiteboardChatAndAnUnconfiguredProviderOff() {
		for (String key : new String[] { "classroom.whiteboard_enabled", "classroom.chat_persist" }) {
			assertThatThrownBy(() -> platformSetting(key, true)).isInstanceOf(ApiException.class)
				.hasMessageContaining("classroom.setting_unavailable");
		}
		// the RealtimeKit adapter is not configured in the tests
		assertThatThrownBy(() -> platformSetting("classroom.provider", "REALTIMEKIT")).isInstanceOf(ApiException.class)
			.hasMessageContaining("classroom.provider_not_configured");
		// the schema bounds the join window and the preset names
		assertThatThrownBy(() -> platformSetting("classroom.join_opens_minutes", 31)).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> platformSetting("classroom.presets.observer", "bad name!")).isInstanceOf(ApiException.class);
		platformSetting("classroom.join_opens_minutes", 0);
		clearPlatformSetting("classroom.join_opens_minutes");
	}

	@Test
	void theGroupPresetNamesMustSayWhatTheyAreSoASwapCannotBeSet() {
		// a group learner preset named for the host or an observer, a group observer preset named for a learner, and a host preset named for
		// a learner or an observer are refused (the clients cannot yet tell them apart by anything but the name)
		for (String[] swapped : new String[][] { { "classroom.presets.group_learner_video", "tutor_host_v" },
				{ "classroom.presets.group_learner_audio", "Group-Observer" }, { "classroom.presets.group_observer", "group_learner_v" },
				{ "classroom.presets.host_video", "group_learner_v" }, { "classroom.presets.host_audio", "the_OBSERVER" } }) {
			assertThatThrownBy(() -> platformSetting(swapped[0], swapped[1])).as(swapped[0] + "=" + swapped[1]).isInstanceOf(ApiException.class)
				.hasMessageContaining("classroom.preset_name_invalid");
		}
	}

	@Test
	void theDataSubjectHookExportsSeatsWithoutNamesAndErasureUnlinksThem() throws Exception {
		Persona parent = person("subject-parent");
		UUID lesson = this.owner.lesson(parent.userId(), SeatRole.LEARNER);
		Instant start = now();
		join(parent, lesson, SeatRole.LEARNER, "Liya", start, start.plus(Duration.ofMinutes(30)));
		com.nemaz.school.governance.PersonalDataHook hook = this.hooks.stream()
			.filter((h) -> h.module().equals("classroom"))
			.findFirst()
			.orElseThrow();
		var export = hook.export(new com.nemaz.school.governance.DataSubject(parent.userId()));
		assertThat(export.isEmpty()).isFalse();
		assertThat(this.json.writeValueAsString(export.data())).doesNotContain("Liya").contains(lesson.toString());
		var result = hook.erase(new com.nemaz.school.governance.ErasureContext(UUID.randomUUID(), parent.userId(), parent.userId(),
				java.util.Set.of()));
		assertThat(result.outcome()).isEqualTo(com.nemaz.school.governance.ErasureResult.Outcome.ERASED);
		UUID room = roomOf(lesson);
		assertThat(count("select count(*) from classroom_seats where room_id = ? and subject_user_id is null and display_name is null "
				+ "and revoked_at is not null", room)).isEqualTo(1);
		assertThat(hook.export(new com.nemaz.school.governance.DataSubject(parent.userId())).isEmpty()).isTrue();
	}

	@org.springframework.beans.factory.annotation.Autowired
	List<com.nemaz.school.governance.PersonalDataHook> hooks;

	private void apply(Type type, String meeting, String session, String seatRef, String peer, Instant joined, Instant left,
			Instant started, Instant ended) {
		this.intake.apply(SimulatedVideoRoomProvider.CODE, new WebhookNotice(UUID.randomUUID().toString(), type, meeting, session,
				seatRef, peer, joined, left, started, ended));
	}

}

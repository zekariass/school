package com.nemaz.school.classroom;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.ClassroomTestKeys;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The provider's webhook ({@code POST /api/v1/classroom/webhooks/realtimekit}), public by design: the RSA signature over the raw
 * body comes first and nothing is stored before it; once per {@code rtk-uuid}; unknown meetings and seats are answered 200 and
 * ignored; joins and leaves become presence of known seats only; the end of a meeting closes its open intervals. This class is the
 * named test of the endpoint's entry in {@code MatrixAllowList}.
 */
@IntegrationTest
class ClassroomWebhookTest extends ClassroomTestSupport {

	@Test
	void aSignedJoinAndLeaveBecomePresenceOfTheSeatOnce() throws Exception {
		Persona parent = person("hook-parent");
		Fixture room = realtimeKitRoom(parent.userId(), SeatRole.LEARNER);
		Instant joined = now();
		String join = participantBody("meeting.participantJoined", room.meetingId(), "sess-1", room.seatRef(), "peer-1", joined, null);
		String eventId = UUID.randomUUID().toString();
		String signature = ClassroomTestKeys.sign(join.getBytes(StandardCharsets.UTF_8));
		assertThat(webhook(join, signature, eventId)).isEqualTo(200);
		assertThat(count("select count(*) from classroom_presence where seat_id = ? and left_at is null", room.seatId())).isEqualTo(1);
		// the same event again (a provider retry): 200, nothing new
		assertThat(webhook(join, signature, eventId)).isEqualTo(200);
		assertThat(count("select count(*) from classroom_presence where seat_id = ?", room.seatId())).isEqualTo(1);
		assertThat(count("select count(*) from classroom_webhook_events where event_id = ?", eventId)).isEqualTo(1);
		// the same notice under another event id: still one join row for the peer
		assertThat(signed(join)).isEqualTo(200);
		assertThat(count("select count(*) from classroom_presence where seat_id = ?", room.seatId())).isEqualTo(1);
		String leave = participantBody("meeting.participantLeft", room.meetingId(), "sess-1", room.seatRef(), "peer-1", joined,
				joined.plusSeconds(300));
		assertThat(signed(leave)).isEqualTo(200);
		assertThat(count("select count(*) from classroom_presence where seat_id = ? and left_at is not null", room.seatId())).isEqualTo(1);
		// the stored event is the normalized notice: type and outcome, never the body
		assertThat(this.jdbc.queryForObject("select event_type from classroom_webhook_events where event_id = ?", String.class, eventId))
			.isEqualTo("PARTICIPANT_JOINED");
		assertThat(count("select count(*) from classroom_webhook_events e where cast(e as text) like ?", "%" + room.seatRef() + "%"))
			.isZero();
	}

	@Test
	void forgedTamperedReserializedAndUnsignedNoticesAreRefusedBeforeAnythingIsStored() throws Exception {
		Persona parent = person("forged-parent");
		Fixture room = realtimeKitRoom(parent.userId(), SeatRole.LEARNER);
		String body = participantBody("meeting.participantJoined", room.meetingId(), "sess-f", room.seatRef(), "peer-f", now(), null);
		byte[] raw = body.getBytes(StandardCharsets.UTF_8);
		String good = ClassroomTestKeys.sign(raw);
		String eventId = UUID.randomUUID().toString();
		// no signature, garbage, a signature by another key, the signature of another body
		assertThat(webhook(body, null, eventId)).isEqualTo(401);
		assertThat(webhook(body, "not-base64!!", eventId)).isEqualTo(401);
		KeyPair other = ClassroomTestKeys.generate();
		assertThat(webhook(body, ClassroomTestKeys.sign(other.getPrivate(), raw), eventId)).isEqualTo(401);
		String tampered = body.replace("peer-f", "peer-g");
		assertThat(webhook(tampered, good, eventId)).isEqualTo(401);
		// the same JSON written differently (spaces) is another body: its signature does not verify
		JsonNode parsed = this.json.readTree(body);
		String pretty = this.json.writerWithDefaultPrettyPrinter().writeValueAsString(parsed);
		assertThat(pretty).isNotEqualTo(body);
		assertThat(webhook(pretty, good, eventId)).isEqualTo(401);
		assertThat(count("select count(*) from classroom_webhook_events where event_id = ?", eventId)).isZero();
		assertThat(count("select count(*) from classroom_presence where seat_id = ?", room.seatId())).isZero();
		// a correct signature without an event id is refused (400: the provider does not retry it)
		assertThat(webhook(body, good, null)).isEqualTo(400);
		// a correct signature over something that is not a JSON object
		String notJson = "[1,2,3]";
		assertThat(webhook(notJson, ClassroomTestKeys.sign(notJson.getBytes(StandardCharsets.UTF_8)), UUID.randomUUID().toString()))
			.isEqualTo(400);
		// and the genuine one is accepted
		assertThat(webhook(body, good, eventId)).isEqualTo(200);
		assertThat(count("select count(*) from classroom_presence where seat_id = ?", room.seatId())).isEqualTo(1);
	}

	@Test
	void unknownMeetingsAndSeatsAreAnsweredButIgnored() throws Exception {
		Persona parent = person("unknown-parent");
		Fixture room = realtimeKitRoom(parent.userId(), SeatRole.LEARNER);
		Fixture otherRoom = realtimeKitRoom(parent.userId(), SeatRole.OBSERVER);
		String unknownMeeting = participantBody("meeting.participantJoined", "rtk-meeting-nobody", "s", room.seatRef(), "peer-u", now(),
				null);
		String unknownSeat = participantBody("meeting.participantJoined", room.meetingId(), "s", "seat" + "x".repeat(30), "peer-u", now(),
				null);
		String seatOfAnotherRoom = participantBody("meeting.participantJoined", room.meetingId(), "s", otherRoom.seatRef(), "peer-u",
				now(), null);
		String other = "{\"event\":\"meeting.chatUpdated\",\"meeting\":{\"id\":\"" + room.meetingId() + "\"}}";
		for (String body : new String[] { unknownMeeting, unknownSeat, seatOfAnotherRoom, other }) {
			assertThat(signed(body)).isEqualTo(200);
		}
		assertThat(count("select count(*) from classroom_presence where seat_id in (?, ?)", room.seatId(), otherRoom.seatId())).isZero();
		assertThat(count("select count(*) from classroom_webhook_events where room_id = ? and status = 'IGNORED'", room.roomId()))
			.isEqualTo(3);
	}

	@Test
	void theEndOfAMeetingClosesOpenIntervalsComputesUsageAndTellsTheOwner() throws Exception {
		Persona tutor = person("end-tutor");
		Fixture room = realtimeKitRoom(tutor.userId(), SeatRole.HOST);
		Instant start = now();
		assertThat(signed(meetingBody("meeting.started", room.meetingId(), "sess-e", start, null))).isEqualTo(200);
		assertThat(signed(participantBody("meeting.participantJoined", room.meetingId(), "sess-e", room.seatRef(), "peer-e", start, null)))
			.isEqualTo(200);
		assertThat(signed(meetingBody("meeting.ended", room.meetingId(), "sess-e", start, start.plusSeconds(600)))).isEqualTo(200);
		assertThat(this.jdbc.queryForObject("select status from classroom_rooms where id = ?", String.class, room.roomId()))
			.isEqualTo("ENDED");
		assertThat(this.jdbc.queryForObject("select session_ids[1] from classroom_rooms where id = ?", String.class, room.roomId()))
			.isEqualTo("sess-e");
		assertThat(this.jdbc.queryForObject("select video_seconds from classroom_usage where seat_id = ?", Long.class, room.seatId()))
			.isEqualTo(600L);
		assertThat(this.events.of(ClassroomMeetingEnded.class).stream().filter((e) -> e.roomId().equals(room.roomId()))).hasSize(1);
	}

	@Test
	void oversizedBodiesAndALimiterOutageAreRefusedAndBearerHeadersAreIgnored() throws Exception {
		String huge = "{\"pad\":\"" + "x".repeat(70_000) + "\"}";
		assertThat(signed(huge)).isEqualTo(413);
		// the limiter fails closed: nothing is processed while Redis is down
		this.rateLimits.set(State.DOWN);
		try {
			Persona parent = person("outage-parent");
			Fixture room = realtimeKitRoom(parent.userId(), SeatRole.LEARNER);
			String body = participantBody("meeting.participantJoined", room.meetingId(), "s", room.seatRef(), "peer-o", now(), null);
			assertThat(signed(body)).isEqualTo(503);
			assertThat(count("select count(*) from classroom_presence where seat_id = ?", room.seatId())).isZero();
		}
		finally {
			this.rateLimits.restore();
		}
		// a bearer header is ignored: a garbage token does not turn the call into a 401 of the sign-in
		Persona parent = person("bearer-parent");
		Fixture room = realtimeKitRoom(parent.userId(), SeatRole.LEARNER);
		String body = participantBody("meeting.participantJoined", room.meetingId(), "s", room.seatRef(), "peer-b", now(), null);
		MvcResult result = this.mvc.perform(post(WEBHOOK).with(ClientAddress.fromRandom())
			.header("Authorization", "Bearer not-a-token")
			.header("rtk-signature", ClassroomTestKeys.sign(body.getBytes(StandardCharsets.UTF_8)))
			.header("rtk-uuid", UUID.randomUUID().toString())
			.contentType(MediaType.APPLICATION_JSON)
			.content(body)).andReturn();
		assertThat(result.getResponse().getStatus()).isEqualTo(200);
	}

	@Test
	void aRealtimeKitNoticeNeverTouchesARoomOfAnotherProvider() throws Exception {
		Persona tutor = person("provider-tutor");
		UUID lesson = this.owner.lesson(tutor.userId(), SeatRole.HOST);
		Instant start = now();
		join(tutor, lesson, SeatRole.HOST, "Tutor", start, start.plusSeconds(1800));
		String meeting = meetingOf(lesson);
		// a simulated room is not a RealtimeKit room: a RealtimeKit notice about its meeting id or seat is unknown
		String body = participantBody("meeting.participantJoined", meeting, "s", seatRef(lesson, tutor.userId(), SeatRole.HOST), "peer-k",
				start, null);
		assertThat(signed(body)).isEqualTo(200);
		String withoutMeeting = body.replace("\"id\":\"" + meeting + "\",", "");
		assertThat(withoutMeeting).doesNotContain(meeting);
		assertThat(signed(withoutMeeting)).isEqualTo(200);
		assertThat(count("select count(*) from classroom_presence p join classroom_seats s on s.id = p.seat_id where s.room_id = ?",
				roomOf(lesson))).isZero();
	}

}

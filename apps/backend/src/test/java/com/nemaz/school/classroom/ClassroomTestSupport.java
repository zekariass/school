package com.nemaz.school.classroom;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.classroom.application.ClassroomEventIntake;
import com.nemaz.school.classroom.application.ClassroomReconciliation;
import com.nemaz.school.classroom.application.ClassroomRetention;
import com.nemaz.school.classroom.infrastructure.SimulatedVideoRoomProvider;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.ClassroomTestKeys;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.DomainEventRecorder;
import com.nemaz.school.support.FakeClassroomOwner;
import com.nemaz.school.support.MutableClock;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Shared helpers of the classroom tests (M45): the test owner's join endpoint, signed provider webhooks, rooms and seats. */
abstract class ClassroomTestSupport {

	static final String WEBHOOK = "/api/v1/classroom/webhooks/realtimekit";

	@Autowired
	MockMvc mvc;

	@Autowired
	JsonMapper json;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	Personas personas;

	@Autowired
	MutableClock clock;

	@Autowired
	SimulatedVideoRoomProvider provider;

	@Autowired
	FakeClassroomOwner owner;

	@Autowired
	Classroom classroom;

	@Autowired
	ClassroomEventIntake intake;

	@Autowired
	ClassroomReconciliation reconciliation;

	@Autowired
	ClassroomRetention retention;

	@Autowired
	SettingsService settings;

	@Autowired
	DomainEventRecorder events;

	@Autowired
	ControllableRateLimitStore rateLimits;

	@AfterEach
	void resetClassroomDoubles() {
		this.clock.reset();
		this.provider.outage(false);
		this.rateLimits.restore();
	}

	Persona person(String label) {
		return this.personas.newUser(label + "-" + UUID.randomUUID().toString().substring(0, 8));
	}

	Instant now() {
		return this.clock.instant();
	}

	/** Joins through the test owner's endpoint; the answer's body (null when not 200). */
	MvcResult joinCall(Persona person, UUID ownerId, SeatRole role, String name, MediaFormat format, Instant start, Instant end)
			throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("role", role.name());
		body.put("displayName", name);
		body.put("mediaFormat", format.name());
		body.put("windowStart", start.toString());
		body.put("windowEnd", end.toString());
		return this.mvc.perform(post("/test/classroom/" + ownerId + "/join").with(person.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(body))).andReturn();
	}

	JsonNode join(Persona person, UUID ownerId, SeatRole role, String name, Instant start, Instant end) throws Exception {
		MvcResult result = joinCall(person, ownerId, role, name, MediaFormat.VIDEO, start, end);
		if (result.getResponse().getStatus() != 200) {
			throw new AssertionError("join answered " + result.getResponse().getStatus() + ": " + result.getResponse().getContentAsString());
		}
		return this.json.readTree(result.getResponse().getContentAsString());
	}

	int joinStatus(Persona person, UUID ownerId, SeatRole role, Instant start, Instant end) throws Exception {
		return joinCall(person, ownerId, role, "Abebe", MediaFormat.VIDEO, start, end).getResponse().getStatus();
	}

	String problemCode(MvcResult result) throws Exception {
		JsonNode body = this.json.readTree(result.getResponse().getContentAsString());
		return body.path("code").asString();
	}

	UUID roomOf(UUID ownerId) {
		return this.jdbc.queryForObject("select id from classroom_rooms where owner_type = ? and owner_id = ?", UUID.class,
				FakeClassroomOwner.TYPE, ownerId);
	}

	String meetingOf(UUID ownerId) {
		return this.jdbc.queryForObject("select provider_meeting_id from classroom_rooms where owner_type = ? and owner_id = ?",
				String.class, FakeClassroomOwner.TYPE, ownerId);
	}

	String seatRef(UUID ownerId, UUID userId, SeatRole role) {
		return this.jdbc.queryForObject("""
				select s.seat_ref from classroom_seats s join classroom_rooms r on r.id = s.room_id
				where r.owner_type = ? and r.owner_id = ? and s.subject_user_id = ? and s.role = ?""", String.class,
				FakeClassroomOwner.TYPE, ownerId, userId, role.name());
	}

	int count(String sql, Object... args) {
		Integer n = this.jdbc.queryForObject(sql, Integer.class, args);
		return (n != null) ? n : 0;
	}

	/** A REALTIMEKIT room of the test owner with one seat, written directly (the adapter is off in the tests). */
	record Fixture(UUID ownerId, UUID roomId, String meetingId, UUID seatId, String seatRef) {
	}

	Fixture realtimeKitRoom(UUID userId, SeatRole role) {
		UUID ownerId = UUID.randomUUID();
		UUID roomId = Ids.newId();
		String meetingId = "rtk-meeting-" + UUID.randomUUID();
		this.jdbc.update("""
				insert into classroom_rooms (id, owner_type, owner_id, provider, provider_meeting_id, media_format, created_at)
				values (?, ?, ?, 'REALTIMEKIT', ?, 'VIDEO', ?)""", roomId, FakeClassroomOwner.TYPE, ownerId, meetingId,
				java.sql.Timestamp.from(now()));
		UUID seatId = Ids.newId();
		String seatRef = "seat" + UUID.randomUUID().toString().replace("-", "");
		this.jdbc.update("""
				insert into classroom_seats (id, room_id, role, subject_user_id, seat_ref, display_name)
				values (?, ?, ?, ?, ?, 'Abebe')""", seatId, roomId, role.name(), userId, seatRef);
		return new Fixture(ownerId, roomId, meetingId, seatId, seatRef);
	}

	String participantBody(String event, String meetingId, String sessionId, String seatRef, String peerId, Instant joinedAt,
			Instant leftAt) {
		Map<String, Object> meeting = new LinkedHashMap<>();
		meeting.put("id", meetingId);
		meeting.put("sessionId", sessionId);
		Map<String, Object> participant = new LinkedHashMap<>();
		participant.put("peerId", peerId);
		participant.put("customParticipantId", seatRef);
		participant.put("joinedAt", joinedAt.toString());
		if (leftAt != null) {
			participant.put("leftAt", leftAt.toString());
		}
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("event", event);
		body.put("meeting", meeting);
		body.put("participant", participant);
		return this.json.writeValueAsString(body);
	}

	String meetingBody(String event, String meetingId, String sessionId, Instant startedAt, Instant endedAt) {
		Map<String, Object> meeting = new LinkedHashMap<>();
		meeting.put("id", meetingId);
		meeting.put("sessionId", sessionId);
		meeting.put("status", "meeting.ended".equals(event) ? "ENDED" : "LIVE");
		meeting.put("startedAt", startedAt.toString());
		if (endedAt != null) {
			meeting.put("endedAt", endedAt.toString());
		}
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("event", event);
		body.put("meeting", meeting);
		if (endedAt != null) {
			body.put("reason", "ALL_PARTICIPANTS_LEFT");
		}
		return this.json.writeValueAsString(body);
	}

	/** Posts a webhook with the given signature and event id headers (null leaves a header out); the status. */
	int webhook(String body, String signature, String eventId) throws Exception {
		return webhookResult(body.getBytes(StandardCharsets.UTF_8), signature, eventId).getResponse().getStatus();
	}

	MvcResult webhookResult(byte[] body, String signature, String eventId) throws Exception {
		MockHttpServletRequestBuilder request = post(WEBHOOK).with(ClientAddress.fromRandom())
			.contentType(MediaType.APPLICATION_JSON)
			.content(body);
		if (signature != null) {
			request = request.header("rtk-signature", signature);
		}
		if (eventId != null) {
			request = request.header("rtk-uuid", eventId);
		}
		return this.mvc.perform(request).andReturn();
	}

	/** A correctly signed webhook with a fresh event id. */
	int signed(String body) throws Exception {
		return webhook(body, ClassroomTestKeys.sign(body.getBytes(StandardCharsets.UTF_8)), UUID.randomUUID().toString());
	}

	void platformSetting(String key, Object value) {
		this.settings.set(key, SettingScope.platform(), this.json.valueToTree(value), this.personas.platformAdmin().userId());
	}

	void clearPlatformSetting(String key) {
		this.settings.clear(key, SettingScope.platform(), this.personas.platformAdmin().userId());
	}

}

package com.nemaz.school.classroom;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.classroom.domain.VideoProviderException;
import com.nemaz.school.classroom.domain.VideoRoomProvider.IssuedParticipant;
import com.nemaz.school.classroom.domain.VideoRoomProvider.ParticipantSpec;
import com.nemaz.school.classroom.domain.WebhookNotice;
import com.nemaz.school.classroom.domain.WebhookNotice.Type;
import com.nemaz.school.classroom.infrastructure.RealtimeKitProperties;
import com.nemaz.school.classroom.infrastructure.SimulatedVideoRoomProvider;
import com.nemaz.school.support.ClassroomTestKeys;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The canary of the classroom: a participant token, the provider's API token and a child's first name never reach the application
 * log, an audit row, a stored event, the classroom's ledger tables (presence, usage, webhook events, rooms) or an error answer; the
 * first name lives only on its seat; webhook bodies are never stored; and every record that holds one of them redacts itself. The
 * adapter's own logs and exceptions with the API token are covered by {@code RealtimeKitVideoRoomProviderTest}.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ClassroomNoSecretLeakTest extends ClassroomTestSupport {

	/** Three dot-separated parts like a JWT, but not shaped like a real one (no secret scanner should mistake it for one). */
	private static final String ISSUED = "hdrCANARYtoken.bodyCANARYtoken7741.sigCANARYtoken7741";

	private static final String CHILD = "Canaryname";

	private static final String BODY_CANARY = "CANARYwebhookBODY5512";

	@Test
	void tokensNamesAndBodiesStayOutOfLogsAuditEventsTablesAndErrors(CapturedOutput output) throws Exception {
		Persona parent = person("leak-parent");
		UUID lesson = this.owner.lesson(parent.userId(), SeatRole.LEARNER);
		Instant start = now();
		Instant end = start.plus(Duration.ofMinutes(30));
		this.provider.nextToken(ISSUED);
		MvcResult joined = joinCall(parent, lesson, SeatRole.LEARNER, CHILD, MediaFormat.VIDEO, start, end);
		assertThat(joined.getResponse().getStatus()).isEqualTo(200);
		assertThat(joined.getResponse().getContentAsString()).contains(ISSUED);
		// refusals of every kind answer codes, never the name or a token
		List<MvcResult> refusals = List.of(joinCall(parent, lesson, SeatRole.LEARNER, CHILD, MediaFormat.AUDIO, start, end),
				joinCall(parent, lesson, SeatRole.OBSERVER, CHILD, MediaFormat.VIDEO, start, end),
				joinCall(parent, lesson, SeatRole.LEARNER, CHILD + "‮", MediaFormat.VIDEO, start, end));
		this.provider.outage(true);
		MvcResult outage = joinCall(parent, lesson, SeatRole.LEARNER, CHILD, MediaFormat.VIDEO, start, end);
		this.provider.outage(false);
		for (MvcResult refusal : refusals) {
			assertThat(refusal.getResponse().getContentAsString()).doesNotContain(CHILD).doesNotContain(ISSUED);
		}
		assertThat(outage.getResponse().getStatus()).isEqualTo(503);
		assertThat(outage.getResponse().getContentAsString()).doesNotContain(CHILD).doesNotContain("simulated_unavailable");

		// presence and the end, then a signed webhook whose body carries a canary, a forged one and a malformed signed one
		String meeting = meetingOf(lesson);
		String seat = seatRef(lesson, parent.userId(), SeatRole.LEARNER);
		this.intake.apply(SimulatedVideoRoomProvider.CODE, new WebhookNotice(UUID.randomUUID().toString(), Type.PARTICIPANT_JOINED, meeting,
				"s-leak", seat, "peer-leak", start, null, null, null));
		this.classroom.end(com.nemaz.school.support.FakeClassroomOwner.TYPE, lesson);
		Fixture rtk = realtimeKitRoom(parent.userId(), SeatRole.LEARNER);
		String body = participantBody("meeting.participantJoined", rtk.meetingId(), "s", rtk.seatRef(), "peer-c", start, null)
			.replace("\"peerId\"", "\"note\":\"" + BODY_CANARY + "\",\"peerId\"");
		assertThat(signed(body)).isEqualTo(200);
		String forged = body.replace("peer-c", "peer-d");
		assertThat(webhook(forged, ClassroomTestKeys.sign(body.getBytes(StandardCharsets.UTF_8)), UUID.randomUUID().toString()))
			.isEqualTo(401);
		String malformed = "{\"" + BODY_CANARY + "\": [unclosed";
		MvcResult refusedMalformed = webhookResult(malformed.getBytes(StandardCharsets.UTF_8),
				ClassroomTestKeys.sign(malformed.getBytes(StandardCharsets.UTF_8)), UUID.randomUUID().toString());
		assertThat(refusedMalformed.getResponse().getStatus()).isEqualTo(400);
		assertThat(refusedMalformed.getResponse().getContentAsString()).doesNotContain(BODY_CANARY);

		Thread.sleep(300);
		for (String secret : List.of(ISSUED, CHILD, BODY_CANARY)) {
			String like = "%" + secret + "%";
			assertThat(output.getAll()).as("log " + secret).doesNotContain(secret);
			assertThat(count("select count(*) from audit_logs where cast(metadata as text) like ? or cast(changes as text) like ?", like, like))
				.as("audit " + secret)
				.isZero();
			assertThat(count("select count(*) from event_publication where serialized_event like ?", like)).as("events " + secret).isZero();
			for (String table : List.of("classroom_presence", "classroom_usage", "classroom_webhook_events", "classroom_rooms")) {
				assertThat(count("select count(*) from " + table + " t where cast(t as text) like ?", like)).as(table + " " + secret).isZero();
			}
		}
		// the token is nowhere at all; the name only on its seat (until the retention job clears it)
		assertThat(count("select count(*) from classroom_seats s where cast(s as text) like ?", "%" + ISSUED + "%")).isZero();
		assertThat(count("select count(*) from classroom_seats s where cast(s as text) like ?", "%" + CHILD + "%")).isEqualTo(1);
		assertThat(count("select count(*) from classroom_seats where display_name = ?", CHILD)).isEqualTo(1);
	}

	@Test
	void recordsThatHoldSecretsRedactThemselves() {
		String secret = "SECRETsecretSECRET4491";
		assertThat(new JoinRequest(SeatRole.LEARNER, UUID.randomUUID(), secret, MediaFormat.VIDEO, Instant.now(), Instant.now()).toString())
			.doesNotContain(secret);
		assertThat(new JoinTicket(secret, Instant.now(), "room", "SIMULATED").toString()).doesNotContain(secret);
		assertThat(new ParticipantSpec("ref", "preset", secret, Instant.now(), Instant.now()).toString()).doesNotContain(secret);
		assertThat(new IssuedParticipant("id", secret, Instant.now()).toString()).doesNotContain(secret);
		assertThat(new RealtimeKitProperties(true, java.net.URI.create("https://api.cloudflare.com/client/v4"), secret, secret,
				"SCHOOL_CLASSROOM_SECRET_" + secret.toUpperCase(), java.net.URI.create("https://api.realtime.cloudflare.com/x"), secret,
				Duration.ofMinutes(1), Duration.ofSeconds(1), Duration.ofSeconds(1), false).toString()).doesNotContain(secret);
		VideoProviderException ex = new VideoProviderException(VideoProviderException.Kind.UNAVAILABLE, "realtimekit_timeout");
		assertThat(ex.getMessage()).isEqualTo("realtimekit_timeout");
		assertThat(ex.getStackTrace()).isEmpty();
	}

}

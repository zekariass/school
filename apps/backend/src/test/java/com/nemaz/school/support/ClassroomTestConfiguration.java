package com.nemaz.school.support;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.classroom.Classroom;
import com.nemaz.school.classroom.JoinRequest;
import com.nemaz.school.classroom.JoinTicket;
import com.nemaz.school.classroom.MediaFormat;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.classroom.infrastructure.RealtimeKitProperties;
import com.nemaz.school.common.security.CurrentUser;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The classroom's test owner (M45; imported by {@link SecurityTestConfiguration}, so the shared context stays one): the
 * {@code TEST_ONLY} owner policy, an owner endpoint that exists only in the tests (outside {@code /api}, so it is no API of the
 * product and has no matrix case), and the webhook key of the tests (a key pair generated per run, pinned through the adapter's
 * properties).
 */
@TestConfiguration(proxyBeanMethods = false)
public class ClassroomTestConfiguration {

	@Bean
	FakeClassroomOwner fakeClassroomOwner() {
		return new FakeClassroomOwner();
	}

	/** The adapter's properties with the tests' public key pinned (the adapter itself stays off). */
	@Bean
	@Primary
	RealtimeKitProperties testRealtimeKitProperties() {
		return new RealtimeKitProperties(false, URI.create("https://api.cloudflare.com/client/v4"), null, null, null,
				URI.create("https://api.realtime.cloudflare.com/.well-known/webhooks.json"), ClassroomTestKeys.publicPem(),
				Duration.ofMinutes(10), Duration.ofSeconds(2), Duration.ofSeconds(5), false);
	}

	/** What an owner's join call takes (the caller is the seat's person). */
	public record JoinBody(SeatRole role, String displayName, MediaFormat mediaFormat, Instant windowStart, Instant windowEnd) {
	}

	/**
	 * How an owner module (M46) is expected to answer a join: authorize first (here: the fake policy, asked again by the classroom),
	 * the token once with {@code Cache-Control: no-store}, never {@code @Idempotent}. Registered as a member class of this
	 * configuration (no {@code @Bean} method).
	 */
	@RestController
	public static class TestClassroomOwnerController {

		private final Classroom classroom;

		TestClassroomOwnerController(Classroom classroom) {
			this.classroom = classroom;
		}

		@PostMapping("/test/classroom/{ownerId}/join")
		public ResponseEntity<JoinTicket> join(@PathVariable UUID ownerId, @RequestBody JoinBody body) {
			JoinTicket ticket = this.classroom.join(FakeClassroomOwner.TYPE, ownerId, new JoinRequest(body.role(), CurrentUser.currentId(),
					body.displayName(), body.mediaFormat(), body.windowStart(), body.windowEnd()));
			return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ticket);
		}

	}

}

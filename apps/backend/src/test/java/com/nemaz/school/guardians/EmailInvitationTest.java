package com.nemaz.school.guardians;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.system.EmailMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Invitations by e-mail after the move to ZeptoMail: refused clearly when this server cannot send e-mail, otherwise the link is sent
 * at once and never queued or stored, and the welcome message of a new adult goes through the durable outbox.
 */
@IntegrationTest
class EmailInvitationTest extends GuardianTestSupport {

	@AfterEach
	void restore() {
		this.messages.resetEmail();
	}

	private static String address() {
		return "invite-" + Ids.newId().toString().substring(24) + "@example.org";
	}

	@Test
	void withoutAMailProviderAnEmailInvitationIsRefusedAndNothingIsCreated() throws Exception {
		Setup s = setup("Email invite off");
		this.messages.setConfigured(false);
		int before = this.jdbc.queryForObject("select count(*) from invitations where school_id = ?", Integer.class, s.schoolId());

		JsonNode problem = post(invitations(s), s.lead(), Map.of("email", address(), "relationshipType", "MOTHER"), 422);

		assertThat(problem.get("code").asString()).isEqualTo("invitation.email_unavailable");
		assertThat(this.jdbc.queryForObject("select count(*) from invitations where school_id = ?", Integer.class, s.schoolId())).isEqualTo(before);
		// phone invitations are not affected
		post(invitations(s), s.lead(), Map.of("phone", newPhone(), "relationshipType", "MOTHER"), 201);
	}

	@Test
	void theLinkIsSentAtOnceAndNeitherItNorTheTokenIsStoredInTheOutbox() throws Exception {
		Setup s = setup("Email invite on");
		String email = address();

		JsonNode invitation = post(invitations(s), s.lead(), Map.of("email", email, "relationshipType", "MOTHER"), 201);

		assertThat(invitation.get("channel").asString()).isEqualTo("EMAIL");
		String message = this.messages.awaitMessage(email);
		String token = tokenIn(message);
		EmailMessage mail = this.messages.emailsTo(email).getFirst();
		assertThat(mail.html()).contains("/invite/" + token);
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where cast(args as text) like ? or last_error like ?",
				Integer.class, "%" + token + "%", "%" + token + "%")).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where template = 'GUARDIAN_INVITATION'", Integer.class)).isZero();
	}

	@Test
	void theWelcomeMessageOfANewAdultIsQueuedDurablyAndSentAfterTheCommit() throws Exception {
		Setup s = setup("Email welcome");
		String email = address();
		this.messages.setConfigured(true);

		// the school adds a guardian by e-mail directly (a new account gets a welcome message)
		JsonNode created = post(school(s.schoolId()) + "/students/" + s.studentId() + "/guardians", s.admin(),
				Map.of("email", email, "name", "Almaz Bekele", "relationshipType", "MOTHER"), 201);

		assertThat(created).isNotNull();
		await().atMost(Duration.ofSeconds(10)).until(() -> !this.messages.emailsTo(email).isEmpty());
		assertThat(this.messages.emailsTo(email).getFirst().subject()).contains("Email welcome");
		UUID user = this.jdbc.queryForObject("select id from users where email = ?", UUID.class, email);
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where user_id = ? and template = 'GUARDIAN_WELCOME'", Integer.class,
				user)).isEqualTo(1);
		// final rows keep no address and no arguments
		assertThat(this.jdbc.queryForMap("select to_address, cast(args as text) as args from email_outbox where user_id = ?", user))
			.containsEntry("to_address", null)
			.containsEntry("args", "[]");
	}

}

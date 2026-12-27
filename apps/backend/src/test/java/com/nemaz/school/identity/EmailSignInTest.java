package com.nemaz.school.identity;

import java.time.Duration;
import java.util.Map;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * E-mail sign-in codes after the move to ZeptoMail: the API says so when this server cannot send e-mail (it never accepts a
 * request it cannot honour), a code is sent at once with a short retry and is never queued or stored, and a permanent refusal is
 * remembered without a code ever reaching the database.
 */
@IntegrationTest
class EmailSignInTest extends AuthTestSupport {

	@AfterEach
	void restore() {
		this.messages.resetEmail();
	}

	private static String address() {
		return "signin-" + Ids.newId().toString().substring(24) + "@example.org";
	}

	@Test
	void metaSaysWhetherThisServerCanSendEmail() throws Exception {
		this.mvc.perform(get("/api/v1/meta")).andExpect(status().isOk()).andExpect(jsonPath("$.emailDeliveryAvailable").value(true));

		this.messages.setConfigured(false);

		this.mvc.perform(get("/api/v1/meta")).andExpect(status().isOk()).andExpect(jsonPath("$.emailDeliveryAvailable").value(false));
	}

	@Test
	void withoutAMailProviderAnEmailCodeRequestIsRefusedClearlyAndPhoneSignInStillWorks() throws Exception {
		String email = address();
		TestUser byMail = user(null, email, "ACTIVE", true);
		TestUser byPhone = userWithPhone();
		this.messages.setConfigured(false);
		int sentBefore = this.messages.emailCount();

		postJson("/api/v1/auth/otp/request", Map.of("email", email)).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("auth.email_unavailable"));
		// the same answer for an address nobody has: nothing about accounts is revealed
		postJson("/api/v1/auth/otp/request", Map.of("email", address())).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.code").value("auth.email_unavailable"));
		requestOtp(byPhone.phone()).andExpect(status().isAccepted());

		assertThat(this.jdbc.queryForObject("select count(*) from otp_challenges where user_id = ?", Integer.class, byMail.id())).isZero();
		assertThat(this.messages.emailCount()).isEqualTo(sentBefore);
	}

	@Test
	void anEmailCodeIsSentAtOnceAndSignsTheUserIn() throws Exception {
		String email = address();
		user(null, email, "ACTIVE", true);

		postJson("/api/v1/auth/otp/request", Map.of("email", email)).andExpect(status().isAccepted());

		String code = this.messages.awaitCode(email);
		postJson("/api/v1/auth/otp/verify", Map.of("email", email, "code", code)).andExpect(status().isOk())
			.andExpect(jsonPath("$.accessToken").isNotEmpty());
		EmailMessage mail = this.messages.emailsTo(email).getFirst();
		assertThat(mail.subject()).isEqualTo("Your sign-in code");
		assertThat(mail.text()).contains(code).contains("--");
		assertThat(mail.html()).contains(code);
	}

	@Test
	void aTransientProviderFailureIsRetriedInProcessSoTheCodeStillArrives() throws Exception {
		String email = address();
		user(null, email, "ACTIVE", true);
		this.messages.script(EmailResult.transientFailure("zeptomail_http_503"), EmailResult.transientFailure("zeptomail_http_503"));

		postJson("/api/v1/auth/otp/request", Map.of("email", email)).andExpect(status().isAccepted());

		await().atMost(Duration.ofSeconds(10)).until(() -> !this.messages.emailsTo(email).isEmpty());
		assertThat(this.messages.emailsTo(email)).hasSize(1);
		// never queued: a code is a secret
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where template in ('SIGN_IN_CODE', 'INVITATION_CODE')",
				Integer.class)).isZero();
	}

	@Test
	void aRefusedAddressNeverTurnsIntoAStoredMessage() throws Exception {
		String email = address();
		user(null, email, "ACTIVE", true);
		this.messages.script(EmailResult.rejectedAddress("zeptomail_invalid_address"));
		int queued = this.jdbc.queryForObject("select count(*) from email_outbox", Integer.class);

		postJson("/api/v1/auth/otp/request", Map.of("email", email)).andExpect(status().isAccepted());

		// the answer is the same, and a refusal does not turn into a stored message
		await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(3)).until(() -> this.messages.emailsTo(email).isEmpty());
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox", Integer.class)).isEqualTo(queued);
	}

}

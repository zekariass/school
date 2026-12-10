package com.nemaz.school.sms;

import java.time.Duration;
import java.util.Map;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.Personas;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the person sees of the SMS controls: the same answer whether or not a number has an account and whether or not a send was
 * held back (a resend inside the cooldown, a number in the cooldown of someone else's request), a per-address cap that does not
 * depend on the number, and a Redis outage that stops the request (503) before any code is made or sent.
 */
@IntegrationTest
class SmsSignInFlowTest extends AuthTestSupport {

	@Autowired
	ControllableRateLimitStore store;

	@Autowired
	StringRedisTemplate redis;

	@AfterEach
	void restore() {
		this.store.restore();
	}

	@Test
	void aResendInsideTheCooldownIsAnsweredAsUsualButNoNewCodeIsMadeAndTheFirstStaysValid() throws Exception {
		TestUser user = userWithPhone();
		String first = requestOtp(user.phone()).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
		String code = this.messages.awaitCode(user.phone());
		String second = requestOtp(user.phone()).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
		assertThat(second).isEqualTo(first);
		assertThat(this.messages.nothingDelivered(user.phone(), Duration.ofMillis(300))).isTrue();
		assertThat(this.jdbc.queryForObject("select count(*) from otp_challenges where destination = ?", Integer.class, user.phone()))
			.isEqualTo(1);
		verifyOtp(user.phone(), code).andExpect(status().isOk());
	}

	@Test
	void theCooldownLooksTheSameForANumberWithoutAnAccount() throws Exception {
		String unknown = Personas.newPhone();
		String a = requestOtp(unknown).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
		String b = requestOtp(unknown).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
		TestUser known = userWithPhone();
		String c = requestOtp(known.phone()).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
		String d = requestOtp(known.phone()).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
		assertThat(a).isEqualTo(b).isEqualTo(c).isEqualTo(d);
	}

	@Test
	void anEmailRequestHasNoSmsCooldown() throws Exception {
		TestUser user = user(null, "cooldown" + System.nanoTime() + "@example.org", "ACTIVE", true);
		postJson("/api/v1/auth/otp/request", Map.of("email", user.email())).andExpect(status().isAccepted());
		this.messages.awaitMessage(user.email());
		postJson("/api/v1/auth/otp/request", Map.of("email", user.email())).andExpect(status().isAccepted());
		this.messages.awaitMessage(user.email());
	}

	@Test
	void oneClientAddressCannotRequestCodesForEndlessNumbers() throws Exception {
		String ip = randomIp();
		int accepted = 0;
		int refused = 0;
		for (int i = 0; i < 14; i++) {
			int status = postJson("/api/v1/auth/otp/request", Map.of("phone", Personas.newPhone()), from(ip)).andReturn().getResponse()
				.getStatus();
			if (status == 202) {
				accepted++;
			}
			else {
				assertThat(status).isEqualTo(429);
				refused++;
			}
		}
		assertThat(accepted).isEqualTo(12);
		assertThat(refused).isEqualTo(2);
	}

	@Test
	void whenRedisIsDownTheRequestIsRefusedBeforeAnythingIsMadeOrSent() throws Exception {
		TestUser user = userWithPhone();
		this.store.set(ControllableRateLimitStore.State.DOWN);
		requestOtp(user.phone()).andExpect(status().isServiceUnavailable());
		this.store.restore();
		assertThat(this.jdbc.queryForObject("select count(*) from otp_challenges where destination = ?", Integer.class, user.phone()))
			.isZero();
		assertThat(this.messages.nothingDelivered(user.phone(), Duration.ofMillis(300))).isTrue();
	}

}

package com.nemaz.school.identity.application;

import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.identity.application.AuthRateLimits.SmsFlow;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.Personas;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Finding 1: what an anonymous caller can cause. The limits of an SMS code request that come before any account is looked up: the
 * address cap now also counts the wider IPv6 network a caller can rotate through, one invitation can only cause so many code texts
 * a day whatever the destinations, and the two flows have their own resend cooldown.
 */
@IntegrationTest
class SmsRequestLimitsTest {

	@Autowired
	AuthRateLimits limits;

	@Test
	void finding1_rotatingThroughTheSixtyFourNetworksOfOneFortyEightNetworkIsStoppedAsOne() {
		// 12 per address and hour (the default), so 48 for the whole /48, however the caller spreads over its /64 networks
		String prefix = "2001:db8:" + Integer.toHexString(ClientAddress.random().hashCode() & 0xffff) + ":";
		for (int i = 0; i < 48; i++) {
			assertThat(this.limits.smsRequest(Personas.newPhone(), prefix + Integer.toHexString(i) + "::1", SmsFlow.SIGN_IN)).isTrue();
		}
		assertThatThrownBy(() -> this.limits.smsRequest(Personas.newPhone(), prefix + "ffff::1", SmsFlow.SIGN_IN))
			.isInstanceOf(ApiException.class)
			.satisfies((ex) -> assertThat(((ApiException) ex).status().value()).isEqualTo(429));
	}

	@Test
	void finding1_oneAddressCapAppliesPerSixtyFourNetworkAsBefore() {
		String address = ClientAddress.random();
		for (int i = 0; i < 12; i++) {
			assertThat(this.limits.smsRequest(Personas.newPhone(), address, SmsFlow.SIGN_IN)).isTrue();
		}
		assertThatThrownBy(() -> this.limits.smsRequest(Personas.newPhone(), address, SmsFlow.SIGN_IN)).isInstanceOf(ApiException.class);
	}

	@Test
	void finding1_oneInvitationCanOnlyCauseFiveCodeTextsADayWhateverTheDestinations() {
		UUID invitation = UUID.randomUUID();
		for (int i = 0; i < 5; i++) {
			this.limits.inviteKeySms(invitation);
		}
		assertThatThrownBy(() -> this.limits.inviteKeySms(invitation)).isInstanceOf(ApiException.class)
			.satisfies((ex) -> assertThat(((ApiException) ex).status().value()).isEqualTo(429));
		// another invitation is not affected
		this.limits.inviteKeySms(UUID.randomUUID());
	}

	@Test
	void finding10_theTwoFlowsHaveTheirOwnResendCooldown() {
		String phone = Personas.newPhone();
		assertThat(this.limits.smsRequest(phone, ClientAddress.random(), SmsFlow.SIGN_IN)).isTrue();
		assertThat(this.limits.smsRequest(phone, ClientAddress.random(), SmsFlow.SIGN_IN)).as("inside the cooldown").isFalse();
		assertThat(this.limits.smsRequest(phone, ClientAddress.random(), SmsFlow.INVITATION)).as("the other flow is its own").isTrue();
	}

}

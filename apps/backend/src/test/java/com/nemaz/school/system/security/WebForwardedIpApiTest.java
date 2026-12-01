package com.nemaz.school.system.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * U-40 through the real filter chain and the real rate limiter (Redis): two web clients behind the one web server get separate
 * buckets, and nobody else can pick the bucket they are counted in. The public emergency endpoint (limited per address) stands in
 * for the sign-in endpoints, which use the same {@code ClientRequests.ip()}.
 */
@IntegrationTest
class WebForwardedIpApiTest extends AuthTestSupport {

	private static final String URL = "/api/v1/safety/emergency-info?country=ET";

	@Autowired
	SettingsService settings;

	@Value("${school.web.forwarded-ip.secret}")
	String secret;

	private UUID admin;

	@BeforeEach
	void limitToTwoAMinute() {
		this.admin = this.personas.platformAdmin().userId();
		this.settings.set("safeguarding.emergency_info.per_minute", SettingScope.platform(), this.json.valueToTree(2), this.admin);
	}

	@AfterEach
	void restoreTheLimit() {
		this.settings.clear("safeguarding.emergency_info.per_minute", SettingScope.platform(), this.admin);
	}

	/** One request as the web server sends it: its own connection address, the secret and the client's address. */
	private int status(String connection, String secretHeader, String... clientIp) throws Exception {
		MockHttpServletRequestBuilder builder = get(URL).with(ClientAddress.from(connection));
		if (secretHeader != null) {
			builder = builder.header("X-School-Web-Secret", secretHeader);
		}
		for (String ip : clientIp) {
			builder = builder.header("X-School-Client-Ip", ip);
		}
		return this.mvc.perform(builder).andReturn().getResponse().getStatus();
	}

	private void useUp(String connection, String secretHeader, String... clientIp) throws Exception {
		assertThat(status(connection, secretHeader, clientIp)).isEqualTo(200);
		assertThat(status(connection, secretHeader, clientIp)).isEqualTo(200);
		assertThat(status(connection, secretHeader, clientIp)).isEqualTo(429);
	}

	@Test
	void twoWebClientsBehindOneWebServerHaveSeparateLimits() throws Exception {
		String web = ClientAddress.random(); // the web server's own address: the same for both
		String alice = ClientAddress.random();
		String bob = ClientAddress.random();
		useUp(web, this.secret, alice);
		// Bob is not affected by Alice having used her limit
		assertThat(status(web, this.secret, bob)).isEqualTo(200);
		assertThat(status(web, this.secret, bob)).isEqualTo(200);
		assertThat(status(web, this.secret, bob)).isEqualTo(429);
		// and Alice is still limited
		assertThat(status(web, this.secret, alice)).isEqualTo(429);
	}

	@Test
	void ipv6ClientsHaveTheirOwnLimitsAndOneClientIsOneKeyWhateverTheTextForm() throws Exception {
		String web = ClientAddress.random();
		useUp(web, this.secret, "2001:db8::1");
		// the same client written another way is the same bucket
		assertThat(status(web, this.secret, "2001:0db8:0000:0000:0000:0000:0000:0001")).isEqualTo(429);
		assertThat(status(web, this.secret, "2001:db8::2")).isEqualTo(200);
	}

	@Test
	void withoutTheSecretOrWithAWrongOneEveryCallerSharesTheConnectionsBucket() throws Exception {
		String attacker = ClientAddress.random();
		// spoofing a different address on every call does not escape the limit of the connection address
		assertThat(status(attacker, null, ClientAddress.random())).isEqualTo(200);
		assertThat(status(attacker, "wrong-secret-value", ClientAddress.random())).isEqualTo(200);
		assertThat(status(attacker, null, ClientAddress.random())).isEqualTo(429);
		assertThat(status(attacker, "wrong-secret-value", ClientAddress.random())).isEqualTo(429);
		assertThat(status(attacker, "", ClientAddress.random())).isEqualTo(429);
		// the right secret from a client that is not the web server is the web server's business: only its own proof counts. A
		// different connection address with no secret is simply a different caller
		assertThat(status(ClientAddress.random(), null)).isEqualTo(200);
	}

	@Test
	void aSpoofedAddressCannotBorrowAnotherClientsAllowance() throws Exception {
		String web = ClientAddress.random();
		String victim = ClientAddress.random();
		String attacker = ClientAddress.random();
		useUp(web, this.secret, victim);
		// the attacker names the victim's address without the secret: counted against the attacker's own connection
		assertThat(status(attacker, null, victim)).isEqualTo(200);
		assertThat(status(attacker, "wrong", victim)).isEqualTo(200);
		assertThat(status(attacker, null, victim)).isEqualTo(429);
		// and the victim's bucket, used up by the web server, is not touched by it
		assertThat(status(web, this.secret, victim)).isEqualTo(429);
	}

	@Test
	void anInvalidOrRepeatedAddressFallsBackToTheConnection() throws Exception {
		String web = ClientAddress.random();
		assertThat(status(web, this.secret, "not-an-ip")).isEqualTo(200);
		assertThat(status(web, this.secret, "203.0.113.7, 198.51.100.1")).isEqualTo(200);
		assertThat(status(web, this.secret, "999.1.1.1")).isEqualTo(429);
		// a valid single address from the same web server is a different bucket
		assertThat(status(web, this.secret, ClientAddress.random())).isEqualTo(200);
		// two address headers: ignored
		assertThat(status(web, this.secret, "198.51.100.1", "198.51.100.2")).isEqualTo(429);
	}

	@Test
	void theDirectConnectionIsUnaffected() throws Exception {
		String direct = ClientAddress.random();
		useUp(direct, null);
		assertThat(status(ClientAddress.random(), null)).isEqualTo(200);
	}

	@Test
	void theSecretIsNeverEchoedInAnAnswer() throws Exception {
		var response = this.mvc.perform(get(URL).with(ClientAddress.fromRandom())
			.header("X-School-Web-Secret", this.secret)
			.header("X-School-Client-Ip", ClientAddress.random())).andReturn().getResponse();
		assertThat(response.getContentAsString()).doesNotContain(this.secret);
		assertThat(response.getHeaderNames()).noneMatch((name) -> name.toLowerCase().startsWith("x-school-web"));
		assertThat(response.getHeaderNames().stream().map(response::getHeader)).noneMatch((value) -> value != null && value.contains(this.secret));
	}

}

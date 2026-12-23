package com.nemaz.school.sms;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.identity.Contacts;
import com.nemaz.school.sms.application.CircuitBreaker;
import com.nemaz.school.sms.application.SmsAdminService;
import com.nemaz.school.sms.application.ProviderRegistry;
import com.nemaz.school.sms.domain.SmsProviderConfig.Kind;
import com.nemaz.school.sms.domain.SmsProviderConfig.WebhookMode;
import com.nemaz.school.support.MockSmsGateway;
import com.nemaz.school.support.Personas;
import com.nemaz.school.support.TestSmsSecrets;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.transaction.support.TransactionTemplate;

/** Shared set-up and clean-up of the SMS integration tests: providers on mock servers, a country, and a clean slate. */

public class SmsTestHarness {

	public static final String SECRET_NAME = "SCHOOL_SMS_SECRET_TEST_TOKEN";

	public static final String SECRET_VALUE = "canary-provider-secret-7c41d2";

	private final SmsAdminService admin;

	private final ProviderRegistry registry;

	private final CircuitBreaker breaker;

	private final TestSmsSecrets secrets;

	private final JdbcTemplate jdbc;

	private final TransactionTemplate tx;

	private final StringRedisTemplate redis;

	private final JsonMapper json;

	public SmsTestHarness(SmsAdminService admin, ProviderRegistry registry, CircuitBreaker breaker, TestSmsSecrets secrets, JdbcTemplate jdbc,
			TransactionTemplate tx, StringRedisTemplate redis, JsonMapper json) {
		this.admin = admin;
		this.registry = registry;
		this.breaker = breaker;
		this.secrets = secrets;
		this.jdbc = jdbc;
		this.tx = tx;
		this.redis = redis;
		this.json = json;
	}

	/** The country of the test phone numbers (a country the seed data enables). */
	public String country() {
		return Contacts.region(Personas.newPhone()).orElseThrow();
	}

	/** A unique valid phone number of {@link #country()}. */
	public String phone() {
		return Personas.newPhone();
	}

	/** A gateway provider on {@code server}: JSON body, success when {@code $.status} is {@code queued}. */
	public void gatewayProvider(String id, MockSmsGateway server, boolean enabled) {
		gatewayProvider(id, server, enabled, WebhookMode.NONE, null, null);
	}

	/** The same with a delivery-receipt webhook ({@code webhookSecretRef} must be given a value with {@link TestSmsSecrets#put}). */
	public void gatewayProvider(String id, MockSmsGateway server, boolean enabled, WebhookMode mode, String header, String secretRef) {
		JsonNode config = this.json.readTree("""
				{"url": "%s", "method": "POST", "headers": {"Authorization": "Bearer {secret:%s}"}, "bodyFormat": "JSON",
				 "bodyTemplate": "{\\"to\\": \\"{to}\\", \\"text\\": \\"{text}\\", \\"from\\": \\"{sender}\\", \\"ref\\": \\"{ref}\\"}",
				 "successJsonPath": "$.status", "successJsonValues": ["queued"], "messageIdJsonPath": "$.id",
				 "errorCodeJsonPath": "$.error", "connectTimeoutMs": 1000, "readTimeoutMs": 700,
				 "receipt": {"messageIdJsonPath": "$.id", "statusJsonPath": "$.state", "deliveredValues": ["DELIVERED"],
				             "failedValues": ["FAILED"], "errorCodeJsonPath": "$.reason"}}"""
			.formatted(server.url("/send/" + id), SECRET_NAME));
		this.secrets.put(SECRET_NAME, SECRET_VALUE);
		this.admin.saveProvider(id, Kind.HTTP_GATEWAY, "Test " + id, enabled, config, mode, header, secretRef, null);
	}

	/** Sign-in codes enabled for the test country with the given providers, in order. */
	public void routeCountry(String senderId, String... providerIds) {
		this.admin.saveCountry(country(), true, List.of(providerIds), senderId, Map.of(), null, "en");
	}

	/** Removes everything a test created: configuration, ledger, alerts, counters, breaker state, secrets. */
	public void reset() {
		this.jdbc.update("delete from sms_country_config");
		this.jdbc.update("delete from sms_providers");
		this.jdbc.update("delete from sms_alerts");
		// the append-only ledger: only its purge function deletes (U-52), here everything before a moment far ahead
		Integer purged;
		do {
			purged = this.jdbc.queryForObject("select purge_sms_delivery_attempts(now() + interval '100 years', 10000)", Integer.class);
		}
		while (purged != null && purged == 10000);
		Set<String> keys = this.redis.keys("rl:sms-*");
		if (keys != null && !keys.isEmpty()) {
			this.redis.delete(keys);
		}
		this.breaker.resetAll();
		this.registry.evict();
		this.secrets.clear();
		this.jdbc.update("delete from settings where key like 'sms.%'");
	}

}

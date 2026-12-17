package com.nemaz.school.sms;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.nemaz.school.IntegrationTest;
import com.nemaz.school.sms.application.CircuitBreaker;
import com.nemaz.school.sms.application.ProviderRegistry;
import com.nemaz.school.sms.application.SmsAdminService;
import com.nemaz.school.sms.application.SmsDispatcher;
import com.nemaz.school.sms.application.SmsRetention;
import com.nemaz.school.sms.domain.SmsProviderConfig.WebhookMode;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.MockSmsGateway;
import com.nemaz.school.support.TestSmsSecrets;
import com.nemaz.school.system.SmsSender.Purpose;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * The canary test of SMS delivery: a code, a message text, a full phone number and a provider credential are planted, every kind
 * of outcome is produced (accepted, retried, rejected, refused, a provider that echoes the number and the code in its error,
 * receipts, the administrator's calls), and none of the four canaries appears in a log line, the ledger, the alerts, the audit rows,
 * the event outbox or an API answer. (The provider is of course sent the text and the number: that is the delivery.)
 */
@IntegrationTest
class SmsNoLeakTest extends AuthTestSupport {

	private static final String CODE = "731942";

	private static final String TEXT = "CANARYTEXT your code is " + CODE;

	private static final String HOOK = "SCHOOL_SMS_SECRET_TEST_HOOK";

	@Autowired
	SmsDispatcher dispatcher;

	@Autowired
	SmsAdminService admin;

	@Autowired
	ProviderRegistry registry;

	@Autowired
	CircuitBreaker breaker;

	@Autowired
	TestSmsSecrets secrets;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	SmsRetention retention;

	SmsTestHarness harness;

	MockSmsGateway server;

	ListAppender<ILoggingEvent> logs;

	@BeforeEach
	void setUp() {
		this.harness = new SmsTestHarness(this.admin, this.registry, this.breaker, this.secrets, this.jdbc, this.tx, this.redis, this.json);
		this.harness.reset();
		this.server = new MockSmsGateway();
		this.logs = new ListAppender<>();
		this.logs.start();
		Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
		root.addAppender(this.logs);
	}

	@AfterEach
	void tearDown() {
		((Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).detachAppender(this.logs);
		this.server.close();
		this.harness.reset();
	}

	private List<String> canaries(String phone) {
		return List.of(phone, phone.substring(1), CODE, "CANARYTEXT", SmsTestHarness.SECRET_VALUE, "hook-canary-value-4417");
	}

	private String logText() {
		StringBuilder sb = new StringBuilder();
		for (ILoggingEvent e : new ArrayList<>(this.logs.list)) {
			sb.append(e.getFormattedMessage()).append('\n');
			if (e.getThrowableProxy() != null) {
				sb.append(ThrowableProxyUtil.asString(e.getThrowableProxy())).append('\n');
			}
		}
		return sb.toString();
	}

	private String tables() {
		StringBuilder sb = new StringBuilder();
		for (String sql : List.of("select row_to_json(t)::text from sms_delivery_attempts t", "select row_to_json(t)::text from sms_alerts t",
				"select row_to_json(t)::text from sms_providers t", "select row_to_json(t)::text from sms_country_config t",
				"select row_to_json(t)::text from audit_logs t where action like 'sms.%'",
				"select row_to_json(t)::text from event_publication t")) {
			sb.append(String.join("\n", this.jdbc.queryForList(sql, String.class))).append('\n');
		}
		return sb.toString();
	}

	@Test
	void noCodeTextNumberOrCredentialIsLoggedStoredAuditedOrAnswered() throws Exception {
		String phone = this.harness.phone();
		this.secrets.put(HOOK, "hook-canary-value-4417");
		this.harness.gatewayProvider("leak-a", this.server, true, WebhookMode.HMAC_SHA256, "X-Signature", HOOK);
		this.harness.gatewayProvider("leak-b", this.server, true);
		this.harness.routeCountry("SCHOOL", "leak-a", "leak-b");
		StringBuilder answers = new StringBuilder();

		// accepted
		this.server.respondWith(200, "{\"status\": \"queued\", \"id\": \"m-1\"}");
		this.dispatcher.dispatch(phone, TEXT, Purpose.SIGN_IN_CODE, "en", null);
		// a provider that echoes the number, the code and the credential in its error text (a clear rejection)
		this.server.respondWith(400, "{\"error\": \"bad number " + phone + " code " + CODE + " key " + SmsTestHarness.SECRET_VALUE + "\"}");
		this.dispatcher.dispatch(this.harness.phone(), TEXT, Purpose.SIGN_IN_CODE, "en", null);
		// transient failures that echo them too, and a failure of the account
		this.server.respondWith(503, "upstream said: " + phone + " " + CODE + " " + SmsTestHarness.SECRET_VALUE);
		this.dispatcher.dispatch(this.harness.phone(), TEXT, Purpose.SIGN_IN_CODE, "en", null);
		this.server.respondWith(401, SmsTestHarness.SECRET_VALUE);
		this.dispatcher.dispatch(this.harness.phone(), TEXT, Purpose.SIGN_IN_CODE, "en", null);
		// refusals: a denied prefix, a number of an unconfigured country, a limiter outage
		this.dispatcher.dispatch("+979" + phone.substring(4), TEXT, Purpose.SIGN_IN_CODE, "en", null);
		this.dispatcher.dispatch("+14155550123", TEXT, Purpose.SIGN_IN_CODE, "en", null);
		// receipts, including a forged one
		String body = "{\"id\": \"m-1\", \"state\": \"FAILED\", \"reason\": \"" + phone + "\"}";
		answers.append(this.mvc.perform(post("/api/v1/sms/receipts/leak-a").contentType(MediaType.APPLICATION_JSON).content(body)
			.header("X-Signature", "deadbeef").with(ClientAddress.fromRandom())).andReturn().getResponse().getContentAsString());
		// the administrator's calls: a bad configuration naming a would-be secret, a limit below its bound
		var admin = this.personas.platformAdmin();
		answers.append(this.mvc.perform(put("/api/v1/platform/sms/providers/leak-c").with(admin.bearer()).contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("kind", "HTTP_GATEWAY", "displayName", "x", "enabled", true, "config",
				Map.of("url", "https://example.org/send", "bodyTemplate", "{\"k\": \"" + SmsTestHarness.SECRET_VALUE + "\"}",
						"headers", Map.of("Authorization", "{secret:DB_PASSWORD}"))))))
			.andReturn().getResponse().getContentAsString());
		answers.append(this.mvc.perform(put("/api/v1/platform/sms/limits").with(admin.bearer()).contentType(MediaType.APPLICATION_JSON)
			.content("{\"values\": {\"sms.signin.resend_cooldown_seconds\": 1}}")).andReturn().getResponse().getContentAsString());
		answers.append(this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/platform/sms/overview")
			.with(admin.bearer())).andReturn().getResponse().getContentAsString());
		answers.append(this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/platform/sms/summary")
			.with(admin.bearer())).andReturn().getResponse().getContentAsString());
		answers.append(this.mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/platform/health/overview")
			.with(admin.bearer())).andReturn().getResponse().getContentAsString());
		this.retention.purgeExpired();

		for (String canary : canaries(phone)) {
			// a canary counts only as a token of its own: a six-digit code may otherwise turn up by chance inside a random id
			// (a UUID ending ...d731942) or the fraction of a timestamp (30.731942+00:00), which is no leak
			java.util.regex.Pattern token = java.util.regex.Pattern
				.compile("(?<![0-9A-Za-z.])" + java.util.regex.Pattern.quote(canary) + "(?![0-9A-Za-z])");
			assertThat(logText()).as("log, canary %s", canary).doesNotContainPattern(token);
			assertThat(tables()).as("tables, canary %s", canary).doesNotContainPattern(token);
			assertThat(answers.toString()).as("answers, canary %s", canary).doesNotContainPattern(token);
		}
		// the ledger is not empty: the test did produce rows of every kind
		assertThat(this.jdbc.queryForList("select distinct status from sms_delivery_attempts", String.class))
			.contains("ACCEPTED", "REJECTED", "FAILED_TRANSIENT", "FAILED_PROVIDER", "SKIPPED");
	}

	@Test
	void theLedgerHasNoColumnThatCouldHoldACodeATextOrAFullNumber() {
		List<String> columns = this.jdbc.queryForList(
				"select column_name from information_schema.columns where table_name = 'sms_delivery_attempts' order by ordinal_position",
				String.class);
		assertThat(columns).containsExactly("id", "event_type", "attempt_id", "occurred_at", "country_code", "provider_id", "purpose",
				"phone_masked", "number_prefix", "status", "provider_ref", "error_code", "cost_text", "attempt_no");
		// and the free-text columns are bounded by constraints
		assertThat(this.jdbc.queryForList("""
				select pg_get_constraintdef(c.oid) from pg_constraint c where c.conrelid = 'sms_delivery_attempts'::regclass and c.contype = 'c'
				""", String.class)).anyMatch((d) -> d.contains("error_code") && d.contains("[a-z0-9_.:-]{1,64}"))
			.anyMatch((d) -> d.contains("phone_masked") && d.contains("<= 24"));
	}

}

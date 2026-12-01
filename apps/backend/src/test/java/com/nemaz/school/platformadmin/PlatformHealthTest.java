package com.nemaz.school.platformadmin;

import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.notifications.application.DeliveryRetryJob;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.Persona;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.aop.Advisor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M13d system health (docs/Safeguarding_Rules.md S7.5): the overview's shape and that it carries no personal data, and the
 * scheduled-job recorder: success and failure are recorded (the exception class, never its message), the job's result and
 * exception pass through unchanged.
 */
@IntegrationTest
class PlatformHealthTest extends AuthTestSupport {

	private static final String OVERVIEW = "/api/v1/platform/health/overview";

	private static final Pattern UUID_SHAPE = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

	@Autowired
	@Qualifier("scheduledJobRunAdvisor")
	Advisor recorder;

	@Autowired
	DeliveryRetryJob retryJob;

	/** Stand-in jobs, proxied with the application's recorder advisor exactly as the real jobs are. */
	public static class TestJobs {

		@Scheduled(fixedDelay = 60_000)
		@SchedulerLock(name = "test.health-success")
		public Integer succeed() {
			return 42;
		}

		@Scheduled(fixedDelay = 60_000)
		@SchedulerLock(name = "test.health-failure")
		public void fail() {
			throw new IllegalStateException("PLANTED-JOB-MESSAGE for +2519 user ZQ7391KX");
		}

	}

	private TestJobs proxied() {
		ProxyFactory factory = new ProxyFactory(new TestJobs());
		factory.setProxyTargetClass(true);
		factory.addAdvisor(this.recorder);
		return (TestJobs) factory.getProxy();
	}

	@Test
	void theRecorderRecordsSuccessAndFailureWithoutChangingTheJob() throws Exception {
		TestJobs jobs = proxied();
		assertThat(jobs.succeed()).isEqualTo(42);
		assertThat(jobs.succeed()).isEqualTo(42);
		assertThatThrownBy(jobs::fail).isInstanceOf(IllegalStateException.class).hasMessageStartingWith("PLANTED-JOB-MESSAGE");
		// a real job, through its Spring proxy
		this.retryJob.retryDue();

		Persona admin = this.personas.platformAdmin();
		String body = this.mvc.perform(get(OVERVIEW).with(admin.bearer())).andExpect(status().isOk()).andReturn().getResponse()
			.getContentAsString();
		JsonNode overview = this.json.readTree(body);
		JsonNode success = job(overview, "test.health-success");
		assertThat(success.get("lastOutcome").asString()).isEqualTo("SUCCESS");
		assertThat(success.get("runsTotal").asLong()).isGreaterThanOrEqualTo(2);
		assertThat(success.get("failuresTotal").asLong()).isZero();
		assertThat(success.path("lastErrorClass").isMissingNode() || success.get("lastErrorClass").isNull()).isTrue();
		assertThat(success.get("running").asBoolean()).isFalse();
		JsonNode failure = job(overview, "test.health-failure");
		assertThat(failure.get("lastOutcome").asString()).isEqualTo("FAILURE");
		assertThat(failure.get("lastErrorClass").asString()).isEqualTo("java.lang.IllegalStateException");
		assertThat(failure.get("failuresTotal").asLong()).isGreaterThanOrEqualTo(1);
		assertThat(job(overview, "notifications.retry-deliveries").get("lastOutcome").asString()).isEqualTo("SUCCESS");
		assertThat(body).doesNotContain("PLANTED").doesNotContain("ZQ7391KX");
		// the message never reaches the table either
		assertThat(this.jdbc.queryForList("select row_to_json(r)::text from scheduled_job_runs r", String.class))
			.allSatisfy((row) -> assertThat(row).doesNotContain("PLANTED"));
	}

	@Test
	void theOverviewListsEveryJobReadinessAndCountsWithoutPersonalData() throws Exception {
		Persona admin = this.personas.platformAdmin();
		// a failed delivery and a failed import, so the counts are not all zero
		UUID person = this.personas.createUser("health-person", "ACTIVE");
		UUID notification = UUID.randomUUID();
		this.jdbc.update("insert into notifications (id, user_id, type_code, title) values (?, ?, 'TEST_NOTIFICATION', 'health title')",
				notification, person);
		this.jdbc.update("""
				insert into notification_deliveries (notification_id, channel, status, last_error, last_attempt_at)
				values (?, 'SMS', 'FAILED', 'provider_down', now())""", notification);
		String body = this.mvc.perform(get(OVERVIEW).with(admin.bearer())).andExpect(status().isOk()).andReturn().getResponse()
			.getContentAsString();
		JsonNode overview = this.json.readTree(body);
		assertThat(overview.get("readiness").get("database").asString()).isEqualTo("UP");
		assertThat(overview.get("readiness").get("redis").asString()).isEqualTo("UP");
		assertThat(overview.get("readiness").get("objectStorage").asString()).isEqualTo("UP");
		assertThat(overview.get("jobs").findValuesAsString("name")).contains("notifications.retry-deliveries", "events.resubmit-incomplete",
				"audit.partitions", "safeguarding.purge-incidents", "identity.purge");
		assertThat(overview.get("eventPublications").has("incomplete")).isTrue();
		assertThat(overview.get("failedDeliveries").findValuesAsString("channel")).containsExactly("PUSH", "EMAIL", "SMS", "VOICE");
		JsonNode sms = overview.get("failedDeliveries").get(2);
		assertThat(sms.get("last24Hours").asLong()).isGreaterThanOrEqualTo(1);
		assertThat(sms.get("last7Days").asLong()).isGreaterThanOrEqualTo(sms.get("last24Hours").asLong());
		assertThat(overview.get("imports").has("failedLast7Days")).isTrue();
		// no person, id, address or message
		assertThat(UUID_SHAPE.matcher(body).find()).isFalse();
		assertThat(body).doesNotContain("health-person").doesNotContain("health title").doesNotContain("provider_down").doesNotContain("@");
		// a day later the failure leaves the 24-hour count
		try {
			this.clock.advance(Duration.ofHours(25));
			JsonNode later = this.json.readTree(this.mvc.perform(get(OVERVIEW).with(admin.bearer())).andReturn().getResponse().getContentAsString());
			assertThat(later.get("failedDeliveries").get(2).get("last7Days").asLong()).isGreaterThanOrEqualTo(1);
		}
		finally {
			this.clock.reset();
		}
	}

	private static JsonNode job(JsonNode overview, String name) {
		for (JsonNode job : overview.get("jobs")) {
			if (job.get("name").asString().equals(name)) {
				return job;
			}
		}
		throw new AssertionError("No job " + name);
	}

}

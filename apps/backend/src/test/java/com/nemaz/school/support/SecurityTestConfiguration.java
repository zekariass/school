package com.nemaz.school.support;

import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.flyway.autoconfigure.FlywayConnectionDetails;

/** Test doubles shared by every integration test (imported by {@code @IntegrationTest}). */
@TestConfiguration(proxyBeanMethods = false)
@Import({ Personas.class, ClassroomTestConfiguration.class })
public class SecurityTestConfiguration {

	/** The migration role's connection, for clean-ups and DDL the runtime login may not run (U-52). */
	@Bean
	DatabaseAdmin databaseAdmin(FlywayConnectionDetails owner) {
		return new DatabaseAdmin(owner);
	}

	@Bean
	@Primary
	MutableClock testClock() {
		return new MutableClock();
	}

	/** Replaces the configured push provider: tests read what would have been pushed. */
	@Bean
	@Primary
	RecordingPushSender recordingPushSender() {
		return new RecordingPushSender();
	}

	/** Replaces the configured malware scanner: clean unless the content says otherwise or a test makes it fail. */
	@Bean
	@Primary
	ControllableScanner controllableScanner() {
		return new ControllableScanner();
	}

	/** The rate-limit counters: real Redis unless a test simulates an outage (see its Javadoc). */
	@Bean
	@Primary
	ControllableRateLimitStore controllableRateLimitStore(StringRedisTemplate redis) {
		return new ControllableRateLimitStore(redis);
	}

	@Bean
	DomainEventRecorder domainEventRecorder() {
		return new DomainEventRecorder();
	}

	/** The translation adapter of the feed: unavailable until a test switches it on. */
	@Bean
	RecordingTranslationProvider recordingTranslationProvider() {
		return new RecordingTranslationProvider();
	}

	/** A Kenyan SMS adapter: proves that the registry picks the adapter of the number's country. */
	@Bean
	RecordingSmsAdapter recordingSmsAdapter() {
		return new RecordingSmsAdapter();
	}

	/** The credentials of SMS providers: a map the tests fill (never the environment). */
	@Bean
	@Primary
	TestSmsSecrets testSmsSecrets() {
		return new TestSmsSecrets();
	}

	/** A target type of a later milestone, registered through the moderation SPIs only (see its Javadoc). */
	@Bean
	FakeModerationTarget fakeModerationTarget() {
		return new FakeModerationTarget();
	}

	@Bean
	@Primary
	RecordingMessages recordingMessages() {
		return new RecordingMessages();
	}

	// t4 tutor inquiries (M27a)
	/** The tutor's listing state: the real one unless a test lets a subscription lapse at once. */
	@Bean
	@Primary
	ControllableTutorListingStatus controllableTutorListingStatus(org.springframework.context.ApplicationContext context) {
		return new ControllableTutorListingStatus(context);
	}

	// t4 tutor services (M44)
	/** The tutor's busy times: none unless a test adds one (the booking milestone's lessons will report through the same port). */
	@Bean
	ControllableBusyTimes controllableBusyTimes() {
		return new ControllableBusyTimes();
	}

	// t3 payments (M22a)
	/** A payable type of a later milestone, registered through the payments SPI only (see its Javadoc). */
	@Bean
	FakePayableSource fakePayableSource() {
		return new FakePayableSource();
	}

	// u34 background reports
	/** A report of a later milestone, registered through the report SPI only (see its Javadoc). */
	@Bean
	ControllableReportSource controllableReportSource(com.nemaz.school.common.security.SchoolGate gate) {
		return new ControllableReportSource(gate);
	}

	// m29 payment reconciliation
	/** The reversal side of the test payable (see its Javadoc). */
	@Bean
	FakePayableReversal fakePayableReversal() {
		return new FakePayableReversal();
	}

}

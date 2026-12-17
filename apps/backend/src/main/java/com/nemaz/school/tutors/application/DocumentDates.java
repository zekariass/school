package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The dates of a verification document's validity (U-62), all in one place. A document of a requirement with a validity period
 * ({@code verification_requirements.validity_months}) is accepted with the <b>issue date the reviewer read on it</b>; it counts until
 * {@code expires_on = issued_on + validity_months} (calendar months, so 15 January plus 12 months is 15 January of the next year), and
 * <b>from {@code expires_on} on it no longer counts</b>. "Today" is the date in the tutor's country (its default time zone), never the
 * server's or the browser's. The SQL that decides who may teach children does the same comparison
 * ({@link DefaultTutorSafeguardingChecks}); this class is for Java callers.
 */
@Component
class DocumentDates {

	private final JdbcClient jdbc;

	private final Clock clock;

	DocumentDates(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** Today's date in the country (its default time zone). */
	LocalDate today(String countryCode) {
		ZoneId zone = this.jdbc.sql("select default_timezone from countries where code = :c")
			.param("c", countryCode)
			.query(String.class)
			.optional()
			.map(ZoneId::of)
			.orElse(ZoneId.of("UTC"));
		return LocalDate.now(this.clock.withZone(zone));
	}

	/** The first day a document issued on {@code issuedOn} no longer counts. */
	static LocalDate expiry(LocalDate issuedOn, int validityMonths) {
		return issuedOn.plusMonths(validityMonths);
	}

	/** Whether a document that expires on {@code expiresOn} no longer counts today ({@code null}: it never expires). */
	static boolean expired(LocalDate today, LocalDate expiresOn) {
		return expiresOn != null && !expiresOn.isAfter(today);
	}

	/** Whole days from today until the document stops counting (zero or negative once it has). */
	static long daysLeft(LocalDate today, LocalDate expiresOn) {
		return ChronoUnit.DAYS.between(today, expiresOn);
	}

}

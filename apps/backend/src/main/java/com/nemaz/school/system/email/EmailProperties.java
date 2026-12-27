package com.nemaz.school.system.email;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outbound e-mail ({@code school.mail.*}, docs/as-built/email-zeptomail.md).
 *
 * <ul>
 * <li>{@code provider}: {@code zeptomail} (the ZeptoMail Send Mail API), {@code smtp} (local Mailpit only; refused in deployed
 * profiles) or {@code none} (nothing is sent and the API says so). Blank counts as {@code none} outside deployed profiles.</li>
 * <li>{@code from}: {@code Name <address>} or a bare address. {@code verifiedDomain}: the sending domain the operator verified in
 * ZeptoMail (SPF and DKIM); a deployed {@code from} must be on it.</li>
 * <li>{@code appUrl}: the web app origin that links in e-mails point to (defaults to the guardian invitation origin).</li>
 * <li>{@code notificationDailyCap}: at most this many notification e-mails per person in 24 hours (account-security
 * notices are exempt).</li>
 * </ul>
 */
@ConfigurationProperties("school.mail")
public record EmailProperties(@DefaultValue("School <no-reply@school.local>") String from, @DefaultValue("") String provider,
		@DefaultValue("") String verifiedDomain, @DefaultValue("") String bounceAddress, @DefaultValue("") String appUrl,
		@DefaultValue("10") int notificationDailyCap, @DefaultValue ZeptoMail zeptomail, @DefaultValue Outbox outbox) {

	/**
	 * {@code token}: the "Send Mail token" of the Mail Agent ({@code Authorization: Zoho-enczapikey <token>}), never printed.
	 * {@code baseUrl}: the API host of the account's data centre (api.zeptomail.com, .eu, .in, ...).
	 * {@code webhookKey}: the Mail Agent's webhook "Authentication Key" (HMAC-SHA256 of the raw body); blank switches the
	 * bounce webhook off.
	 */
	public record ZeptoMail(@DefaultValue("") String token, @DefaultValue("https://api.zeptomail.com") URI baseUrl,
			@DefaultValue("PT10S") Duration timeout, @DefaultValue("") String webhookKey,
			@DefaultValue("PT10M") Duration webhookTolerance, @DefaultValue("120") int webhookPerMinute,
			@DefaultValue("65536") int webhookMaxBytes) {

		@Override
		public String toString() {
			return "ZeptoMail[baseUrl=" + this.baseUrl + ", token=" + (this.token.isBlank() ? "unset" : "set") + "]";
		}

	}

	/**
	 * {@code maxAge}: a pending e-mail older than this is given up (a welcome message days late only confuses).
	 * {@code maxAttempts}: attempts before it is declared dead. {@code retention}: how long finished rows (no address, no
	 * arguments) are kept. {@code suppressionRetention}: how long an undeliverable address is remembered.
	 */
	public record Outbox(@DefaultValue("PT24H") Duration maxAge, @DefaultValue("8") int maxAttempts,
			@DefaultValue("50") int batch, @DefaultValue("P30D") Duration retention,
			@DefaultValue("P730D") Duration suppressionRetention) {
	}

}

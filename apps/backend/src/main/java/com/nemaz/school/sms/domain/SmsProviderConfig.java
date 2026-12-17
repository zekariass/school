package com.nemaz.school.sms.domain;

import java.time.Instant;

import tools.jackson.databind.JsonNode;

/**
 * One configured provider (a row of {@code sms_providers}). {@code config} never holds a secret value: a credential is the NAME of
 * an environment variable. {@code webhookMode}: how a delivery receipt proves it comes from the provider.
 */
public record SmsProviderConfig(String id, Kind kind, String displayName, boolean enabled, JsonNode config, WebhookMode webhookMode,
		String webhookHeader, String webhookSecretRef, Instant updatedAt) {

	/** The adapter that serves the provider. */
	public enum Kind {

		/** A generic HTTP gateway configured by data. */
		HTTP_GATEWAY,
		/** Africa's Talking. */
		AFRICASTALKING

	}

	/** How a receipt is authenticated. */
	public enum WebhookMode {

		/** Receipts are not accepted for this provider. */
		NONE,
		/** HMAC-SHA256 of the raw body with the shared secret, hex or base64, in {@code webhookHeader}. */
		HMAC_SHA256,
		/** The shared secret itself in {@code webhookHeader} (for a provider that cannot sign, behind a proxy that adds it). */
		TOKEN_HEADER

	}

}

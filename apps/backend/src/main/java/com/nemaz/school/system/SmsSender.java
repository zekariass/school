package com.nemaz.school.system;

/**
 * Outbound SMS. Exactly one implementation is active, chosen by {@code school.sms.provider}: {@code console} (the log; only in
 * the local and test profiles or with {@code school.sms.allow-console=true}) or {@code routed} (production: the {@code sms}
 * module sends through the providers a platform administrator configured per country, with limits, budgets and a delivery
 * ledger). The application refuses to start without one. Implementations must never log the full number, the text or a code.
 */
public interface SmsSender {

	void send(String phoneE164, String text);

	/**
	 * Sends {@code text} for {@code purpose}. The production sender applies the limits that belong to it (a sign-in code counts
	 * against the per-phone code cap and the resend cooldown); the default is the plain send.
	 */
	default void send(String phoneE164, String text, Purpose purpose) {
		send(phoneE164, text);
	}

	/** Why a text is sent: it decides which limits apply and how the attempt is recorded. */
	enum Purpose {

		/** A one-time sign-in code to an existing verified account (OTP). Has its own reserved share of a country's rate and budgets. */
		SIGN_IN_CODE,
		/** The one-time code of an invitation (the number may belong to no account yet): limited to a share of the country's rate and budgets. */
		INVITE_CODE,
		/** An invitation or welcome text. */
		INVITATION,
		/** A notice (an announcement text). */
		NOTICE,
		/** An administrator's test message to their own number. */
		TEST

	}

}

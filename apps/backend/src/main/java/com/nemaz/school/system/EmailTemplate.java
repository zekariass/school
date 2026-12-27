package com.nemaz.school.system;

/**
 * The e-mails the platform sends: a subject and body message key (message bundles, both languages), the footer key and whether
 * the message holds a secret. A {@code secret} template (a one-time code, an invitation link) is only ever sent with
 * {@link EmailSender#sendNow}; {@link EmailOutbox} refuses it, so a secret never reaches the database.
 *
 * <p>
 * Arguments are the {@code {0}}, {@code {1}}... of the message, all strings, escaped when the HTML part is written.
 */
public enum EmailTemplate {

	/** {0} code, {1} minutes. */
	SIGN_IN_CODE("auth.otp.email.subject", "auth.otp.email.body", "email.footer.code", true),
	/** {0} code, {1} minutes. */
	INVITATION_CODE("auth.invite_otp.email.subject", "auth.invite_otp.email.body", "email.footer.code", true),
	/** {0} school, {1} link, {2} days. */
	GUARDIAN_INVITATION("guardian.invite.email.subject", "guardian.invite.email.body", "email.footer.invitation", true),
	/** {0} school. */
	GUARDIAN_WELCOME("guardian.welcome.email.subject", "guardian.welcome.email.body", "email.footer.account", false),
	/** {0} school. */
	STAFF_WELCOME("staff.welcome.email.subject", "staff.welcome.email.body", "email.footer.account", false),
	/** {0} school, {1} title (the subject is the title). */
	ANNOUNCEMENT("announcement.email.subject", "announcement.email.body", "email.footer.announcement", false),
	/** {0} school, {1} title, {2} text (the subject is the title). */
	ANNOUNCEMENT_WITH_TEXT("announcement.email.subject", "announcement.email.body_with_text", "email.footer.announcement", false),
	/** {0} title, {1} text (the body, or the title again), {2} link to the app. */
	NOTIFICATION("email.notification.subject", "email.notification.body", "email.footer.notification", false);

	private final String subjectKey;

	private final String bodyKey;

	private final String footerKey;

	private final boolean secret;

	EmailTemplate(String subjectKey, String bodyKey, String footerKey, boolean secret) {
		this.subjectKey = subjectKey;
		this.bodyKey = bodyKey;
		this.footerKey = footerKey;
		this.secret = secret;
	}

	public String subjectKey() {
		return this.subjectKey;
	}

	public String bodyKey() {
		return this.bodyKey;
	}

	public String footerKey() {
		return this.footerKey;
	}

	/** True when the arguments hold a one-time code or a link that grants access: never queued, never stored. */
	public boolean secret() {
		return this.secret;
	}

}

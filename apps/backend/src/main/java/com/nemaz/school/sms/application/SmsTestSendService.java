package com.nemaz.school.sms.application;

import java.time.Duration;
import java.util.Locale;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.Masking;
import com.nemaz.school.identity.UserDirectory;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.system.RateLimiter.FailureMode;
import com.nemaz.school.system.SmsSender.Purpose;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;

/**
 * An administrator's test message to their OWN verified number (never one they type): proves that the routing, the credentials and
 * the limits of the country work end to end. It goes through the same dispatcher as a sign-in code, so the caps and budgets apply
 * to it too. The text is a fixed sentence (no code); the answer is only the outcome and a code, and the audit row holds the masked
 * number and the outcome. Three test messages per administrator per hour, fail closed.
 */
@Service
public class SmsTestSendService {

	static final String LIMIT_CODE = "sms.test_rate_limited";

	@Schema(name = "SmsTestSendResult")
	public record Result(@NotNull @Schema(allowableValues = { "SENT", "REFUSED", "FAILED" }) String status, String code, String providerId,
			@NotNull String maskedNumber) {
	}

	private final UserDirectory users;

	private final SmsDispatcher dispatcher;

	private final RateLimiter limiter;

	private final MessageSource messages;

	private final AuditLog audit;

	SmsTestSendService(UserDirectory users, SmsDispatcher dispatcher, RateLimiter limiter, MessageSource messages, AuditLog audit) {
		this.users = users;
		this.dispatcher = dispatcher;
		this.limiter = limiter;
		this.messages = messages;
		this.audit = audit;
	}

	public Result send(UUID actorId, Locale locale) {
		this.limiter.consume("sms-test-send-actor", actorId.toString(), 3, Duration.ofHours(1), LIMIT_CODE, FailureMode.CLOSED);
		String phone = this.users.verifiedContacts(actorId).map(UserDirectory.VerifiedContacts::phoneE164).orElse(null);
		if (phone == null || phone.isBlank()) {
			throw ApiException.unprocessable("sms.test_no_number");
		}
		String text = this.messages.getMessage("sms.test.message", null, locale);
		SmsDispatcher.Outcome outcome = this.dispatcher.dispatch(phone, text, Purpose.TEST, locale.getLanguage(), null);
		this.audit.record(AuditEntry.of("sms.test_send", (outcome.sent()) ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE)
			.target("user", actorId)
			.metadata("number", Masking.phone(phone))
			.metadata("status", outcome.status().name())
			.metadata("code", outcome.code())
			.metadata("provider", outcome.providerId()));
		return new Result(outcome.status().name(), outcome.code(), outcome.providerId(), Masking.phone(phone));
	}

}

package com.nemaz.school.system.ratelimit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every rate limit in the code names its failure mode, and a limit may fail OPEN only when its bucket is in the reviewed list
 * below. Sign-in, guessing and privileged reads are CLOSED. Adding an OPEN limit means adding its bucket here, with a reason.
 */
class RateLimitCallersTest {

	/** Buckets whose loss during a short Redis outage is harmless, or which must never be blocked. */
	private static final Set<String> OPEN = Set.of(
			// exports of one's own school (audited, permission-checked)
			"attendance-export", "staff-attendance-export", "points-export", "announcement-export",
			// flood control of a person's own content and actions
			"absence-report", "import-create", "points-home-award", "feed-comment-user", "feed-contribution-user",
			"portfolio-comment", "portfolio-create", "messaging-send-minute", "messaging-send-hour", "announcement-publish", "announcement-remind", "media-upload-user", "rt-ticket", "sync",
			// t1 assignments (M17a): a teacher's new assignments and a student's attempts per day, floods of one's own content; a retry of
			// an offline submission must not be refused because Redis is down
			"assignment-create", "assignment-submit",
			// t1 assignments groups and extensions (M17c): a reviewing teacher's group, mark and deadline changes of their own class per
			// day, a flood of one's own content (every write is authorized and audited; nothing is read through them)
			"assignment-group", "assignment-extension",
			// t1 portfolio, full (M20): a student's new collections per day and a teacher's feedback per hour, floods of one's own
			// content (every write is checked and audited; nothing is read through them)
			"portfolio-collection-create", "portfolio-feedback",
			// sms production delivery: the sampling of refusal rows of the SMS ledger (losing it only means more rows for a short while;
			// it never lets a message through, that is the closed buckets of SmsGate)
			"sms-ledger-refusals",
			// reports and safety information must stay reachable
			"feed-report-user", "messaging-report", "moderation-report", "safeguarding-raise", "safety-emergency-info");

	/** Buckets that must fail closed (sign-in, guessing, privileged reads of children's data). */
	private static final Set<String> MUST_BE_CLOSED = Set.of(
			// translation (docs/as-built/translation.md): every provider call costs money and sends families' text to a third party; during a
			// Redis outage translation answers 503 (cached translations are read before the limit and stay available)
			"translation-user", "translation-school-day",
			"otp-request-destination", "otp-request-ip", "otp-verify-destination",
			// u51 second factor: code checks per account, challenge answers per address, enrolments, resets
			"mfa-verify-user", "mfa-verify-user-day", "mfa-challenge-ip", "mfa-enrol-user", "mfa-reset-actor",
			"invite-otp-destination", "invite-otp-ip", "invite-otp-verify-destination", "user-lookup-actor", "login-code-ip-total",
			"login-code-ip-failed", "login-code-prefix-failed", "password-identifier", "password-ip", "password-change-user",
			"invite-key-ip-total", "invite-key-ip-failed", "invite-key-prefix-failed", "attendance-checkin",
			"attendance-checkin-session", "attendance-scan", "platform-user-search-actor", "support-open-agent",
			"support-read-agent", "safeguarding-list", "safeguarding-open", "messaging-review-list", "messaging-review-read",
			"moderation-content",
			// t3 payments (M22a): the unauthenticated webhook, each attempt and check that calls a provider, and the money report
			"payment-webhook-ip", "payment-initiate-user", "payment-confirm-user", "payment-reconciliation-export",
			// t3 fees (M31b): recording cash, cheques and slips, and the second person's verify, reject and void (money records)
			"fee-payment-record-user", "fee-payment-decide-user",
			// t3 fees (M31b): making the PDF of a receipt
			"fee-receipt-print-user",
			// t2 lesson planning (M39-pdf): making the PDF of a plan (staff-written teaching text, one render per call)
			"lesson-plan-print-user",
			// t3 fees (M31b follow-up, D47): requesting a use of credit or recording a return, and the second person's decisions
			"fee-credit-record-user", "fee-credit-decide-user",
			// t3 fees (M31d): the CSV exports of children's names with amounts
			"fee-report-export",
			// t1 marklists (M40): the CSV exports of a class's marks and ranks
			"marklist-export",
			// t1 exams (M42): guessing the access code of an exam
			"exam-access-code",
			// t1 report cards (M41): the public check of a printed document (guessing), issuing, and printing from a snapshot
			// sms production delivery: the SMS code request's address cap and resend cooldown, the administrator's test message and
			// the public delivery-receipt endpoint (the caps, rates and budgets of SmsGate are closed too: SmsDeliveryTest)
			"sms-request-ip", "sms-request-ip48", "invite-key-sms-day", "sms-resend-cooldown", "sms-test-send-actor", "sms-receipt-address",
			"document-verify-address", "document-verify-failures", "document-verify-prefix", "reportcards-issue", "reportcards-render",
			// M45 online classroom: the public webhook of the video provider, and every join (it mints a token at the provider)
			"classroom-webhook-ip", "classroom-join-user",
			// M46 individual lessons: each hold takes a tutor's time (money follows), every booking write, the reads of lessons (children's first
			// names) and the platform's read of a booking with the family's dispute note
			"tutoring-hold-user", "tutoring-booking-write", "tutoring-booking-read", "tutoring-ops-read",
			// M47 group classes: reads and writes of classes, enrolments and sessions, and the directory-like search and class reads
			"tutoring-group-read", "tutoring-group-write", "tutoring-group-search", "tutoring-group-search-day", "tutoring-group-class",
			// M49 payouts and reports: a tutor's payout writes, finance's read of a full account number, the finance report and its export
			"tutoring-payout-write", "tutoring-payout-read", "tutoring-payout-number-read", "tutoring-report", "tutoring-report-export",
			// d46 school payouts: a school's account registration, finance's read of a full account number, every payout decision and the
			// statement and balance exports (money)
			"settlement-account-write", "settlement-number-read", "settlement-payout-write", "settlement-export",
			// u34 background reports: asking for a report of children's data or of money records to be prepared
			"report-job-start",
			// m29 payment reconciliation: the reconciliation's status queries to a provider (a run stops rather than ask without limits),
			// finance's run requests, reversals, discrepancy decisions and lookups by reference (money and references)
			"payment-reconcile-provider", "payment-reconcile-request", "payment-reversal-write", "payment-discrepancy-write",
			"payment-reconcile-lookup");

	private static final Pattern CALL = Pattern.compile("\\.(consume|check|consumeStrict)\\(");

	private static final Pattern BUCKET = Pattern.compile("^\\s*\"([^\"]+)\"");

	private static final Pattern MODE = Pattern.compile("FailureMode\\.(OPEN|CLOSED)\\s*$");

	record Call(String file, String method, String bucket, String mode) {
	}

	private static List<Call> calls() throws IOException {
		List<Call> calls = new ArrayList<>();
		try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
			files.filter((f) -> f.toString().endsWith(".java") && !f.toString().contains("/system/")).forEach((f) -> {
				String source;
				try {
					source = Files.readString(f);
				}
				catch (IOException ex) {
					throw new UncheckedIOException(ex);
				}
				if (!source.contains("RateLimiter")) {
					return;
				}
				Matcher m = CALL.matcher(source);
				while (m.find()) {
					String before = source.substring(Math.max(0, m.start() - 20), m.start());
					if (!before.endsWith("limiter")) {
						continue;
					}
					int depth = 1;
					int i = m.end();
					while (depth > 0) {
						char c = source.charAt(i++);
						depth += (c == '(') ? 1 : (c == ')') ? -1 : 0;
					}
					String args = source.substring(m.end(), i - 1);
					Matcher bucket = BUCKET.matcher(args);
					Matcher mode = MODE.matcher(args);
					calls.add(new Call(f.getFileName().toString(), m.group(1), bucket.find() ? bucket.group(1) : "<variable>",
							mode.find() ? mode.group(1) : "<none>"));
				}
			});
		}
		return calls;
	}

	@Test
	void everyLimitNamesItsFailureModeAndOnlyReviewedBucketsFailOpen() throws IOException {
		List<Call> calls = calls();
		assertThat(calls).hasSizeGreaterThan(50);
		for (Call call : calls) {
			assertThat(call.method()).as("%s uses consume or check with a mode", call).isNotEqualTo("consumeStrict");
			assertThat(call.mode()).as("%s names its failure mode", call).isIn("OPEN", "CLOSED");
			if (call.mode().equals("OPEN")) {
				assertThat(OPEN).as("%s may fail open only when reviewed", call).contains(call.bucket());
			}
			if (MUST_BE_CLOSED.contains(call.bucket())) {
				assertThat(call.mode()).as("%s must fail closed", call).isEqualTo("CLOSED");
			}
		}
		TreeMap<String, String> byBucket = new TreeMap<>();
		calls.forEach((c) -> byBucket.merge(c.bucket(), c.mode(), (a, b) -> a.equals(b) ? a : "MIXED"));
		assertThat(byBucket.keySet()).containsAll(MUST_BE_CLOSED);
		assertThat(byBucket).doesNotContainValue("MIXED");
	}

}

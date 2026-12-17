package com.nemaz.school.audit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.DatabaseAdmin;
import com.nemaz.school.support.Personas;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The append-only guards of {@code consent_records}, {@code audit_logs} (every partition, also ones created later),
 * {@code point_transactions} and the other ledgers, with two walls (U-52): the application's own role (the runtime login this
 * test's {@code JdbcTemplate} connects with) has no UPDATE, DELETE or TRUNCATE on them, and the trigger refuses the change even
 * for the owner of the tables ({@link DatabaseAdmin}). An insert works. A delete passes only inside the retention hatch, which
 * only the migration role's purge functions open (the custom setting {@code school.retention_purge} that any role may set opens
 * nothing any more), and the hatch never lets an update through. Only the named retention jobs call a purge function.
 */
@IntegrationTest
class AppendOnlyTablesTest {

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate tx;

	@Autowired
	Personas personas;

	@Autowired
	DatabaseAdmin databaseAdmin;

	/** Deletes through the retention hatch, as a purge function does (as the owner: the runtime role cannot open it). */
	private int purge(String sql, Object... args) {
		return this.databaseAdmin.purge(sql, args);
	}

	/** The owner opens the hatch and tries {@code sql}: refused if it is anything but a delete. */
	private void assertHatchRefusesUpdate(String table, String sql, Object... args) {
		assertThatThrownBy(() -> this.databaseAdmin.tx().executeWithoutResult((status) -> {
			this.databaseAdmin.jdbc().execute("select retention_purge_begin('test.cleanup')");
			this.databaseAdmin.jdbc().update(sql, args);
		})).as(sql).hasMessageContaining(table + " is append-only");
	}

	/** A statement in an ordinary application transaction (what any request path runs in). */
	private void inRequestTransaction(String sql, Object... args) {
		this.tx.executeWithoutResult((status) -> this.jdbc.update(sql, args));
	}

	/**
	 * Refused for the application (its role lacks the privilege, or the trigger says no where the privilege is kept for the changes
	 * the trigger allows), in a transaction and outside one; and refused by the trigger for the owner, who has every privilege.
	 */
	private void assertRefused(String table, String sql, Object... args) {
		assertThatThrownBy(() -> inRequestTransaction(sql, args)).as(sql)
			.satisfies((ex) -> assertThat(causes(ex)).containsAnyOf(table + " is append-only", "permission denied for table " + table));
		// outside a transaction too
		assertThatThrownBy(() -> this.jdbc.update(sql, args)).as(sql)
			.satisfies((ex) -> assertThat(causes(ex)).containsAnyOf(table + " is append-only", "permission denied for table " + table));
		// the second wall: the trigger stops the owner of the table as well
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update(sql, args)).as("owner: " + sql)
			.hasMessageContaining(table + " is append-only");
	}

	/**
	 * TRUNCATE is transactional: each attempt runs in a transaction that is rolled back whatever happens. The application's role
	 * has no TRUNCATE anywhere; the statement trigger refuses it for the owner.
	 */
	private void assertTruncateRefused(String table) {
		assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> {
			status.setRollbackOnly();
			this.jdbc.execute("truncate " + table);
		})).hasStackTraceContaining("permission denied");
		assertThatThrownBy(() -> this.databaseAdmin.tx().executeWithoutResult((status) -> {
			status.setRollbackOnly();
			this.databaseAdmin.jdbc().execute("truncate " + table);
		})).hasMessageContaining("is append-only");
	}

	/** The messages of an exception and its causes (Spring's message for a privilege error leaves the database's text out). */
	static String causes(Throwable ex) {
		StringBuilder text = new StringBuilder();
		for (Throwable t = ex; t != null; t = t.getCause()) {
			text.append(t.getMessage()).append('\n');
		}
		return text.toString();
	}

	private UUID newUser() {
		UUID id = Ids.newId();
		this.jdbc.update("insert into users (id, given_name, display_name, phone_e164, status) values (?, 'Ledger', 'Ledger test', ?, 'ACTIVE')",
				id, Personas.newPhone());
		return id;
	}

	@Test
	void consentRecordsRefuseUpdateDeleteAndTruncate() {
		UUID subject = newUser();
		UUID version = this.jdbc.queryForObject("select id from policy_versions order by id limit 1", UUID.class);
		UUID id = Ids.newId();
		this.tx.executeWithoutResult((status) -> this.jdbc.update("""
				insert into consent_records (id, policy_version_id, consent_type, subject_user_id, granted_by_name, decision, method,
				                             recorded_by)
				values (?, ?, 'MEDIA_PUBLICATION', ?, 'Paper guardian', 'GRANTED', 'PAPER_RECORDED_BY_SCHOOL', ?)""", id, version,
				subject, subject));
		try {
			assertRefused("consent_records", "update consent_records set decision = 'DENIED' where id = ?", id);
			assertRefused("consent_records", "delete from consent_records where id = ?", id);
			assertTruncateRefused("consent_records");
			// the escape hatch lets a delete through, never an update
			assertHatchRefusesUpdate("consent_records", "update consent_records set decision = 'DENIED' where id = ?", id);
			assertThat(this.jdbc.queryForObject("select decision from consent_records where id = ?", String.class, id))
				.isEqualTo("GRANTED");
		}
		finally {
			assertThat(purge("delete from consent_records where id = ?", id)).isEqualTo(1);
		}
		// the old escape hatch, a custom setting any role may set, opens nothing any more: neither for the application nor for the owner
		UUID second = Ids.newId();
		this.jdbc.update("""
				insert into consent_records (id, policy_version_id, consent_type, subject_user_id, granted_by_name, decision, method,
				                             recorded_by)
				values (?, ?, 'MEDIA_PUBLICATION', ?, 'Paper guardian', 'DENIED', 'PAPER_RECORDED_BY_SCHOOL', ?)""", second, version,
				subject, subject);
		try {
			assertRefused("consent_records", "delete from consent_records where id = ?", second);
			assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> {
				this.jdbc.queryForObject("select set_config('school.retention_purge', 'on', true)", String.class);
				this.jdbc.update("delete from consent_records where id = ?", second);
			})).hasStackTraceContaining("permission denied for table consent_records");
			assertThatThrownBy(() -> this.databaseAdmin.tx().executeWithoutResult((status) -> {
				this.databaseAdmin.jdbc().queryForObject("select set_config('school.retention_purge', 'on', true)", String.class);
				this.databaseAdmin.jdbc().update("delete from consent_records where id = ?", second);
			})).hasMessageContaining("consent_records is append-only");
		}
		finally {
			assertThat(purge("delete from consent_records where id = ?", second)).isEqualTo(1);
		}
		this.jdbc.update("delete from users where id = ?", subject);
	}

	@Test
	void auditLogsRefuseUpdateDeleteAndTruncateInEveryPartition() {
		String marker = "test.append_only." + UUID.randomUUID();
		this.jdbc.update("insert into audit_logs (action, outcome) values (?, 'SUCCESS')", marker);
		try {
			assertRefused("audit_logs", "update audit_logs set outcome = 'DENIED' where action = ?", marker);
			assertRefused("audit_logs", "delete from audit_logs where action = ?", marker);
			assertTruncateRefused("audit_logs");
			// a partition addressed directly is guarded as well
			String partition = this.jdbc.queryForObject("select tableoid::regclass::text from audit_logs where action = ?",
					String.class, marker);
			assertRefused("audit_logs", "delete from " + partition + " where action = ?", marker);
		}
		finally {
			assertThat(purge("delete from audit_logs where action = ?", marker)).isEqualTo(1);
		}

		// every partition carries the row trigger, the default one included
		List<String> unguarded = this.jdbc.queryForList("""
				select c.relname from pg_inherits i join pg_class c on c.oid = i.inhrelid
				where i.inhparent = 'audit_logs'::regclass
				  and not exists (select 1 from pg_trigger t where t.tgrelid = c.oid and t.tgname = 'tr_audit_logs_append_only')""",
				String.class);
		assertThat(unguarded).isEmpty();

		// a partition created later (as the monthly maintenance does, through the owner's function: the application's role may
		// not create one itself) gets the trigger without any migration, and the application only insert and select on it
		String later = "audit_logs_y2099m01";
		assertThatThrownBy(() -> this.jdbc.execute("create table " + later + " partition of audit_logs for values from "
				+ "('2099-01-01 00:00:00+00') to ('2099-02-01 00:00:00+00')")).hasStackTraceContaining("permission denied for schema public");
		assertThat(this.jdbc.queryForObject("select audit_logs_ensure_partition(date '2099-01-17')", String.class)).isEqualTo(later);
		try {
			assertThat(this.jdbc.queryForObject("select string_agg(p, ',' order by p) from unnest(array['SELECT', 'INSERT', 'UPDATE', "
					+ "'DELETE', 'TRUNCATE']) p where has_table_privilege(current_user, cast(? as regclass), p)", String.class, later))
				.isEqualTo("INSERT,SELECT");
			this.jdbc.update("insert into audit_logs (occurred_at, action, outcome) values ('2099-01-15 00:00:00+00', ?, 'SUCCESS')",
					marker);
			assertRefused("audit_logs", "update audit_logs set outcome = 'DENIED' where action = ?", marker);
			assertRefused("audit_logs", "delete from " + later + " where action = ?", marker);
			assertThat(purge("delete from audit_logs where action = ?", marker)).isEqualTo(1);
		}
		finally {
			this.databaseAdmin.jdbc().execute("drop table if exists " + later);
		}
	}

	/** sms production delivery: the delivery ledger and its receipts are never edited; only the retention hatch deletes. */
	@Test
	void smsDeliveryAttemptsRefuseEditsAndOnlyTheRetentionHatchDeletes() {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into sms_delivery_attempts (id, event_type, country_code, provider_id, purpose, phone_masked, number_prefix, status, error_code)
				values (?, 'SEND', 'ET', 'ledger-test', 'SIGN_IN_CODE', '+2519****567', '+251911', 'REJECTED', 'invalid_number')""", id);
		UUID receipt = Ids.newId();
		this.jdbc.update("""
				insert into sms_delivery_attempts (id, event_type, attempt_id, country_code, provider_id, purpose, status)
				values (?, 'RECEIPT', ?, 'ET', 'ledger-test', 'SIGN_IN_CODE', 'DELIVERED')""", receipt, id);
		try {
			assertRefused("sms_delivery_attempts", "update sms_delivery_attempts set status = 'ACCEPTED' where id = ?", id);
			assertRefused("sms_delivery_attempts", "update sms_delivery_attempts set error_code = null where id = ?", receipt);
			assertRefused("sms_delivery_attempts", "delete from sms_delivery_attempts where id = ?", id);
			// a receipt is applied once
			assertThatThrownBy(() -> this.jdbc.update("""
					insert into sms_delivery_attempts (event_type, attempt_id, status) values ('RECEIPT', ?, 'DELIVERED')""", id))
				.hasMessageContaining("ux_sms_attempts_receipt");
			// the hatch deletes, never updates
			assertHatchRefusesUpdate("sms_delivery_attempts", "update sms_delivery_attempts set status = 'ACCEPTED' where id = ?", id);
			assertThat(this.jdbc.queryForObject("select status from sms_delivery_attempts where id = ?", String.class, id))
				.isEqualTo("REJECTED");
		}
		finally {
			assertThat(purge("delete from sms_delivery_attempts where id in (?, ?)", id, receipt)).isEqualTo(2);
		}
	}

	@Test
	void pointTransactionsRefuseUpdateDeleteAndTruncate() {
		UUID schoolId = this.personas.newSchool("Ledger school");
		UUID student = this.personas.newStudent(schoolId, "Ledger Kid");
		UUID category = Ids.newId();
		this.jdbc.update("insert into point_categories (id, school_id, name_i18n) values (?, ?, '{\"en\": \"Ledger\"}')", category,
				schoolId);
		Map<String, Object> ctx = Map.of("school_id", schoolId, "student_id", student, "year_id",
				this.personas.currentYear(schoolId), "category_id", category);
		UUID id = Ids.newId();
		this.tx.executeWithoutResult((status) -> this.jdbc.update("""
				insert into point_transactions (id, school_id, student_id, context, academic_year_id, category_id, polarity, points,
				                                awarder_role)
				values (?, ?, ?, 'SCHOOL', ?, ?, 'POSITIVE', 1, 'SYSTEM')""", id, ctx.get("school_id"), ctx.get("student_id"),
				ctx.get("year_id"), ctx.get("category_id")));
		try {
			assertRefused("point_transactions", "update point_transactions set points = 10 where id = ?", id);
			assertRefused("point_transactions", "delete from point_transactions where id = ?", id);
			assertTruncateRefused("point_transactions");
			assertThat(this.jdbc.queryForObject("select points from point_transactions where id = ?", Integer.class, id)).isEqualTo(1);
		}
		finally {
			assertThat(purge("delete from point_transactions where id = ?", id)).isEqualTo(1);
			this.jdbc.update("delete from point_categories where id = ?", category);
		}
	}

	/**
	 * The old escape hatch (a custom setting) is gone from the code, and only the named retention jobs call a purge function of the
	 * database ({@code select purge_...(...)}); no request or user input reaches one.
	 */
	@Test
	void onlyTheRetentionJobsCallAPurgeFunction() throws IOException {
		Pattern oldHatch = Pattern.compile("school\\.retention_purge");
		Pattern call = Pattern.compile("select purge_[a-z_]+\\(");
		List<String> users;
		try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
			users = files.filter((f) -> f.toString().endsWith(".java")).filter((f) -> {
				try {
					String source = Files.readString(f);
					assertThat(oldHatch.matcher(source).find()).as("%s mentions the old escape hatch", f).isFalse();
					return call.matcher(source).find();
				}
				catch (IOException ex) {
					throw new java.io.UncheckedIOException(ex);
				}
			}).map((f) -> f.getFileName().toString()).sorted().toList();
		}
		// t6 governance (M21a): the portfolio retention, which is also the portfolio erasure of a data-subject request
		// t1 marklists (M40): the grading retention (GradingRecords.purgeAmendments), which purges the ledger of amendments to published results
		// t2 lesson planning (M39): the lesson-plan retention, which is also the erasure of a data-subject request (the append-only
		// submissions and decisions are refused/inserted/purged in lessonplans.LessonPlanDatabaseTest)
		// sms production delivery: the SMS ledger retention (the ledger is refused/inserted/purged in smsDeliveryAttemptsRefuseEditsAndOnlyTheRetentionJobDeletes)
		// t1 report cards (M41): the report cards retention (DocumentRecords.erase), which is also the erasure of a data-subject request
		// (issued documents are refused/inserted/purged in reportcards.ReportCardApiTest and ReportCardGovernanceTest)
		// M45 online classroom: the classroom retention (presence is refused/inserted/purged in classroomPresenceRefusesEditsAndOnlyTheRetentionHatchDeletes)
		// M21b: the erasure of a student's QR check-in ledger and points ledger (a data-subject request, never a request path)
		assertThat(users).containsExactly("AttendanceLedgerErasure.java", "ClassroomRetention.java", "DocumentRecords.java",
				"EngagementLedgerErasure.java", "GradingRecords.java", "LessonPlanRetention.java", "ModerationRetention.java",
				"PortfolioRetention.java", "SafeguardingRetention.java", "SmsRetention.java");
	}

	/** M46 individual lessons: the tutor's wallet ledger is never edited or truncated; only the retention hatch deletes. */
	@Test
	void tutorWalletEntriesRefuseEditsAndOnlyTheRetentionHatchDeletes() {
		UUID tutor = newUser();
		UUID id = Ids.newId();
		// M49: a payout entry names its payout request (a method, an account and a PAID request of the tutor)
		UUID account = Ids.newId();
		UUID payout = Ids.newId();
		this.jdbc.update("insert into tutor_payout_methods (code, country_code, kind, name) values ('M49_LEDGER_BANK', 'ET', 'BANK', 'Ledger bank') on conflict do nothing");
		this.jdbc.update("""
				insert into tutor_payout_accounts (id, tutor_id, method_code, country_code, holder_name, account_envelope, account_last4)
				values (?, ?, 'M49_LEDGER_BANK', 'ET', 'Ledger Tutor', 'v1.test.nonce.sealed-number-placeholder', '0000')""", account, tutor);
		this.jdbc.update("""
				insert into tutor_payout_requests (id, tutor_id, account_id, country_code, amount_minor, currency_code, second_approval_required, requested_at)
				values (?, ?, ?, 'ET', 1000, 'ETB', false, now())""", payout, tutor, account);
		this.jdbc.update("""
				insert into tutor_wallet_entries (id, tutor_id, payout_request_id, entry_type, amount_minor, currency_code, created_at)
				values (?, ?, ?, 'PAYOUT', 1000, 'ETB', now())""", id, tutor, payout);
		try {
			assertRefused("tutor_wallet_entries", "update tutor_wallet_entries set amount_minor = 1 where id = ?", id);
			assertRefused("tutor_wallet_entries", "delete from tutor_wallet_entries where id = ?", id);
			assertTruncateRefused("tutor_wallet_entries");
			// a booking's entry of a kind is written once
			assertThatThrownBy(() -> this.jdbc.update("""
					insert into tutor_wallet_entries (tutor_id, entry_type, amount_minor, currency_code, created_at) values (?, 'EARNING_PENDING', 1, 'ETB', now())""",
					tutor)).hasMessageContaining("check");
			// the hatch deletes, never updates
			assertHatchRefusesUpdate("tutor_wallet_entries", "update tutor_wallet_entries set amount_minor = 2 where id = ?", id);
		}
		finally {
			assertThat(purge("delete from tutor_wallet_entries where id = ?", id)).isEqualTo(1);
			this.jdbc.update("delete from tutor_payout_requests where id = ?", payout);
			this.jdbc.update("delete from tutor_payout_accounts where id = ?", account);
		}
	}

	/** M45 online classroom: presence (verified provider notices and report rows) is never edited; only the retention hatch deletes. */
	@Test
	void classroomPresenceRefusesEditsAndOnlyTheRetentionHatchDeletes() {
		UUID room = Ids.newId();
		UUID seat = Ids.newId();
		this.jdbc.update("""
				insert into classroom_rooms (id, owner_type, owner_id, provider, provider_meeting_id, media_format)
				values (?, 'TEST_ONLY', ?, 'SIMULATED', ?, 'VIDEO')""", room, UUID.randomUUID(), "ledger-" + room);
		this.jdbc.update("insert into classroom_seats (id, room_id, role, seat_ref) values (?, ?, 'HOST', ?)", seat, room,
				"ledgerSeatRef" + room.toString().replace("-", ""));
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into classroom_presence (id, seat_id, peer_id, joined_at, left_at, source)
				values (?, ?, 'peer-ledger', now() - interval '10 minutes', now(), 'WEBHOOK')""", id, seat);
		try {
			assertRefused("classroom_presence", "update classroom_presence set left_at = now() where id = ?", id);
			assertRefused("classroom_presence", "delete from classroom_presence where id = ?", id);
			assertTruncateRefused("classroom_presence");
			// the same leave notice is recorded once
			assertThatThrownBy(() -> this.jdbc.update("""
					insert into classroom_presence (id, seat_id, peer_id, joined_at, left_at, source)
					values (?, ?, 'peer-ledger', now() - interval '9 minutes', now(), 'WEBHOOK')""", Ids.newId(), seat))
				.hasMessageContaining("ux_classroom_presence_leave");
			// the hatch deletes, never updates
			assertHatchRefusesUpdate("classroom_presence", "update classroom_presence set left_at = null where id = ?", id);
		}
		finally {
			assertThat(purge("delete from classroom_presence where id = ?", id)).isEqualTo(1);
			this.jdbc.update("delete from classroom_seats where id = ?", seat);
			this.jdbc.update("delete from classroom_rooms where id = ?", room);
		}
	}

	/**
	 * t3 fees (M31b): the money history. payment_allocations and student_fee_credits refuse UPDATE, DELETE and TRUNCATE; receipts
	 * refuse DELETE, TRUNCATE and every change but the one-time void; manual_payments never change what was recorded and move only
	 * forward; receipt_sequences only count up by one. The retention hatch deletes (never updates).
	 */
	@Test
	void feePaymentHistoryRefusesEditsAndDeletesButTheRetentionHatchDeletes() {
		UUID schoolId = this.personas.newSchool("Fee ledger school");
		UUID student = this.personas.newStudent(schoolId, "Fee ledger kid");
		UUID recorder = newUser();
		UUID verifier = newUser();
		String currency = this.jdbc.queryForObject("select c.default_currency_code from schools s join countries c on c.code = s.country_code "
				+ "where s.id = ?", String.class, schoolId);
		UUID invoice = Ids.newId();
		this.jdbc.update("""
				insert into invoices (id, school_id, invoice_number, student_id, currency_code, issue_date, due_date, subtotal_minor, total_minor, status)
				values (?, ?, 'INV-LEDGER-1', ?, ?, current_date, current_date + 7, 1000, 1000, 'ISSUED')""", invoice, schoolId, student, currency);
		UUID manual = Ids.newId();
		this.jdbc.update("""
				insert into manual_payments (id, school_id, student_id, invoice_id, method, amount_minor, currency_code, received_on, recorded_by,
				                             recorded_at)
				values (?, ?, ?, ?, 'CASH', 1500, ?, current_date, ?, now())""", manual, schoolId, student, invoice, currency, recorder);
		UUID allocation = Ids.newId();
		UUID credit = Ids.newId();
		UUID receipt = Ids.newId();
		int year = java.time.LocalDate.now().getYear();
		try {
			// a recorded payment is never edited, and it cannot jump to VOIDED; a verification by the recorder is refused by the CHECK
			assertRefused("manual_payments", "update manual_payments set amount_minor = 1 where id = ?", manual);
			assertRefused("manual_payments", "update manual_payments set status = 'VOIDED', voided_by = ?, voided_at = now(), "
					+ "void_reason_code = 'ERROR', void_mode = 'SECOND_PERSON' where id = ?", verifier, manual);
			assertThatThrownBy(() -> this.jdbc.update("update manual_payments set status = 'VERIFIED', verified_by = recorded_by, "
					+ "verified_at = now(), verification_mode = 'SECOND_PERSON' where id = ?", manual)).hasMessageContaining("ck_manual_payments_verifier");
			this.jdbc.update("update manual_payments set status = 'VERIFIED', verified_by = ?, verified_at = now(), "
					+ "verification_mode = 'SECOND_PERSON' where id = ?", verifier, manual);
			assertRefused("manual_payments", "update manual_payments set verified_by = ? where id = ?", recorder, manual);
			assertRefused("manual_payments", "update manual_payments set status = 'PENDING', verified_by = null, verified_at = null, "
					+ "verification_mode = null where id = ?", manual);
			assertRefused("manual_payments", "delete from manual_payments where id = ?", manual);

			this.jdbc.update("""
					insert into payment_allocations (id, school_id, manual_payment_id, invoice_id, amount_minor, allocated_at)
					values (?, ?, ?, ?, 1000, now())""", allocation, schoolId, manual, invoice);
			assertRefused("payment_allocations", "update payment_allocations set amount_minor = 1 where id = ?", allocation);
			assertRefused("payment_allocations", "delete from payment_allocations where id = ?", allocation);
			assertTruncateRefused("payment_allocations");

			this.jdbc.update("""
					insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, manual_payment_id, created_at)
					values (?, ?, ?, ?, 500, 'OVERPAYMENT', ?, now())""", credit, schoolId, student, currency, manual);
			assertRefused("student_fee_credits", "update student_fee_credits set amount_minor = 1 where id = ?", credit);
			assertRefused("student_fee_credits", "delete from student_fee_credits where id = ?", credit);
			assertTruncateRefused("student_fee_credits");

			// the counter starts at 1 and counts up by exactly one, and is never deleted
			this.jdbc.update("insert into receipt_sequences (school_id, receipt_year, last_no) values (?, ?, 1)", schoolId, year);
			assertThatThrownBy(() -> this.jdbc.update("update receipt_sequences set last_no = last_no + 2 where school_id = ?", schoolId))
				.hasMessageContaining("receipt_sequences counts up by one");
			assertThatThrownBy(() -> this.jdbc.update("update receipt_sequences set last_no = last_no - 1 where school_id = ?", schoolId))
				.hasMessageContaining("receipt_sequences counts up by one");
			assertThatThrownBy(() -> this.jdbc.update("delete from receipt_sequences where school_id = ?", schoolId))
				.hasMessageContaining("receipt_sequences counts up by one");
			assertThatThrownBy(() -> this.jdbc.update("insert into receipt_sequences (school_id, receipt_year, last_no) values (?, ?, 5)", schoolId,
					year - 1)).hasMessageContaining("receipt_sequences counts up by one");

			this.jdbc.update("""
					insert into receipts (id, school_id, receipt_year, receipt_seq, receipt_no, student_id, manual_payment_id, method, amount_minor,
					                      currency_code, allocated_minor, credit_minor, lines, content_sha256, issued_by, issued_at)
					values (?, ?, ?, 1, 'RCT-LEDGER-1', ?, ?, 'CASH', 1500, ?, 1000, 500, '[]'::jsonb, ?, ?, now())""", receipt, schoolId, year,
					student, manual, currency, "a".repeat(64), verifier);
			assertRefused("receipts", "update receipts set amount_minor = 1, allocated_minor = 1, credit_minor = 0 where id = ?", receipt);
			assertRefused("receipts", "update receipts set lines = '[{\"type\": \"CREDIT\"}]'::jsonb where id = ?", receipt);
			assertRefused("receipts", "delete from receipts where id = ?", receipt);
			assertTruncateRefused("receipts");
			// the one-time void passes; after it the receipt is final
			this.jdbc.update("update receipts set status = 'VOIDED', voided_at = now(), voided_by = ?, void_reason_code = 'ERROR' where id = ?",
					verifier, receipt);
			assertRefused("receipts", "update receipts set status = 'ISSUED', voided_at = null, voided_by = null, void_reason_code = null "
					+ "where id = ?", receipt);
			assertRefused("receipts", "update receipts set void_reason_code = 'OTHER' where id = ?", receipt);
			// the escape hatch lets a delete through, never an update
			assertHatchRefusesUpdate("payment_allocations", "update payment_allocations set amount_minor = 7 where id = ?", allocation);
		}
		finally {
			assertThat(purge("delete from receipts where id = ?", receipt)).isLessThanOrEqualTo(1);
			assertThat(purge("delete from student_fee_credits where id = ?", credit)).isLessThanOrEqualTo(1);
			assertThat(purge("delete from payment_allocations where id = ?", allocation)).isLessThanOrEqualTo(1);
			assertThat(purge("delete from manual_payments where id = ?", manual)).isEqualTo(1);
		}
	}

	/**
	 * t3 fees (M31b follow-up, D47): a credit in use. fee_credit_applications and fee_credit_returns never change what was requested
	 * or recorded, move only forward and keep their decisions; student_fee_credits refuses a balance below zero and a reversal that
	 * does not undo exactly one movement of the same account. The retention hatch deletes (never updates).
	 */
	@Test
	void feeCreditUseRefusesEditsGuardsTheBalanceAndTheRetentionHatchDeletes() {
		UUID schoolId = this.personas.newSchool("Fee credit ledger school");
		UUID student = this.personas.newStudent(schoolId, "Fee credit ledger kid");
		UUID recorder = newUser();
		UUID verifier = newUser();
		String currency = this.jdbc.queryForObject("select c.default_currency_code from schools s join countries c on c.code = s.country_code "
				+ "where s.id = ?", String.class, schoolId);
		UUID invoice = Ids.newId();
		this.jdbc.update("""
				insert into invoices (id, school_id, invoice_number, student_id, currency_code, issue_date, due_date, subtotal_minor, total_minor, status)
				values (?, ?, 'INV-CREDIT-1', ?, ?, current_date, current_date + 7, 1000, 1000, 'ISSUED')""", invoice, schoolId, student, currency);
		UUID manual = Ids.newId();
		this.jdbc.update("""
				insert into manual_payments (id, school_id, student_id, method, amount_minor, currency_code, received_on, recorded_by, recorded_at,
				                             allow_credit)
				values (?, ?, ?, 'CASH', 500, ?, current_date, ?, now(), true)""", manual, schoolId, student, currency, recorder);
		UUID application = Ids.newId();
		UUID creditReturn = Ids.newId();
		try {
			this.jdbc.update("update manual_payments set status = 'VERIFIED', verified_by = ?, verified_at = now(), "
					+ "verification_mode = 'SECOND_PERSON' where id = ?", verifier, manual);
			UUID overpayment = Ids.newId();
			this.jdbc.update("""
					insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, manual_payment_id, created_at)
					values (?, ?, ?, ?, 500, 'OVERPAYMENT', ?, now())""", overpayment, schoolId, student, currency, manual);

			this.jdbc.update("""
					insert into fee_credit_applications (id, school_id, student_id, invoice_id, amount_minor, currency_code, requested_by, requested_at)
					values (?, ?, ?, ?, 300, ?, ?, now())""", application, schoolId, student, invoice, currency, recorder);
			assertRefused("fee_credit_applications", "update fee_credit_applications set amount_minor = 1 where id = ?", application);
			assertRefused("fee_credit_applications", "update fee_credit_applications set status = 'VOIDED', voided_by = ?, voided_at = now(), "
					+ "void_reason_code = 'ERROR', void_mode = 'SECOND_PERSON' where id = ?", verifier, application);
			assertThatThrownBy(() -> this.jdbc.update("update fee_credit_applications set status = 'APPLIED', approved_by = requested_by, "
					+ "approved_at = now(), approval_mode = 'SECOND_PERSON' where id = ?", application))
				.hasMessageContaining("ck_fee_credit_applications_approver");
			this.jdbc.update("update fee_credit_applications set status = 'APPLIED', approved_by = ?, approved_at = now(), "
					+ "approval_mode = 'SECOND_PERSON' where id = ?", verifier, application);
			assertRefused("fee_credit_applications", "update fee_credit_applications set approved_by = ? where id = ?", recorder, application);
			assertRefused("fee_credit_applications", "delete from fee_credit_applications where id = ?", application);

			UUID applied = Ids.newId();
			this.jdbc.update("""
					insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, credit_application_id, created_at)
					values (?, ?, ?, ?, -300, 'APPLIED', ?, now())""", applied, schoolId, student, currency, application);

			// a return without a number is cash only
			assertThatThrownBy(() -> this.jdbc.update("""
					insert into fee_credit_returns (id, school_id, student_id, method, amount_minor, currency_code, returned_on, recorded_by, recorded_at)
					values (?, ?, ?, 'BANK_TRANSFER', 300, ?, current_date, ?, now())""", Ids.newId(), schoolId, student, currency, recorder))
				.hasMessageContaining("ck_fee_credit_returns_reference");
			this.jdbc.update("""
					insert into fee_credit_returns (id, school_id, student_id, method, amount_minor, currency_code, returned_on, recorded_by, recorded_at)
					values (?, ?, ?, 'CASH', 300, ?, current_date, ?, now())""", creditReturn, schoolId, student, currency, recorder);
			assertRefused("fee_credit_returns", "update fee_credit_returns set amount_minor = 1 where id = ?", creditReturn);
			assertRefused("fee_credit_returns", "update fee_credit_returns set reference = 'X' where id = ?", creditReturn);
			assertRefused("fee_credit_returns", "delete from fee_credit_returns where id = ?", creditReturn);
			this.jdbc.update("update fee_credit_returns set status = 'VERIFIED', verified_by = ?, verified_at = now(), "
					+ "verification_mode = 'SECOND_PERSON' where id = ?", verifier, creditReturn);

			// 200 is left: a return of 300 would take the credit below zero
			assertThatThrownBy(() -> this.jdbc.update("""
					insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, credit_return_id, created_at)
					values (?, ?, ?, ?, -300, 'RETURNED', ?, now())""", Ids.newId(), schoolId, student, currency, creditReturn))
				.hasMessageContaining("never goes below zero");
			// a reversal undoes exactly one movement: the opposite amount, the same source
			assertThatThrownBy(() -> this.jdbc.update("""
					insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, credit_application_id, reverses_id,
					                                 created_at)
					values (?, ?, ?, ?, 1000, 'REVERSAL', ?, ?, now())""", Ids.newId(), schoolId, student, currency, application, applied))
				.hasMessageContaining("a reversal undoes exactly one movement");
			assertThatThrownBy(() -> this.jdbc.update("""
					insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, manual_payment_id, reverses_id,
					                                 created_at)
					values (?, ?, ?, ?, 300, 'REVERSAL', ?, ?, now())""", Ids.newId(), schoolId, student, currency, manual, applied))
				.hasMessageContaining("a reversal undoes exactly one movement");
			this.jdbc.update("""
					insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, credit_application_id, reverses_id,
					                                 created_at)
					values (?, ?, ?, ?, 300, 'REVERSAL', ?, ?, now())""", Ids.newId(), schoolId, student, currency, application, applied);
			assertThat(this.jdbc.queryForObject("select sum(amount_minor) from student_fee_credits where student_id = ?", Long.class, student))
				.isEqualTo(500L);
			assertRefused("student_fee_credits", "update student_fee_credits set amount_minor = 1 where id = ?", applied);
		}
		finally {
			purge("delete from student_fee_credits where school_id = ?", schoolId);
			assertThat(purge("delete from fee_credit_applications where id = ?", application)).isLessThanOrEqualTo(1);
			assertThat(purge("delete from fee_credit_returns where id = ?", creditReturn)).isLessThanOrEqualTo(1);
			assertThat(purge("delete from manual_payments where id = ?", manual)).isEqualTo(1);
		}
	}

	/**
	 * t3 fees (M31b, cash sessions): a session changes only its status and only as its closings say, a closing's figures never change
	 * and its decision is made once. The retention hatch deletes (never updates).
	 */
	@Test
	void cashSessionsRefuseEditsAndDeletesButTheRetentionHatchDeletes() {
		UUID schoolId = this.personas.newSchool("Cash session ledger school");
		UUID cashier = newUser();
		UUID signer = newUser();
		String currency = this.jdbc.queryForObject("select c.default_currency_code from schools s join countries c on c.code = s.country_code "
				+ "where s.id = ?", String.class, schoolId);
		UUID session = Ids.newId();
		UUID count = Ids.newId();
		this.jdbc.update("""
				insert into cash_sessions (id, school_id, cashier_id, currency_code, opening_float_minor, opened_at)
				values (?, ?, ?, ?, 100, now())""", session, schoolId, cashier, currency);
		try {
			assertRefused("cash_sessions", "update cash_sessions set opening_float_minor = 1 where id = ?", session);
			assertRefused("cash_sessions", "update cash_sessions set status = 'SIGNED_OFF' where id = ?", session);
			assertRefused("cash_sessions", "update cash_sessions set status = 'CLOSED' where id = ?", session);
			assertRefused("cash_sessions", "delete from cash_sessions where id = ?", session);
			this.jdbc.update("""
					insert into cash_session_counts (id, school_id, session_id, cashier_id, counted_by, attempt, expected_minor, counted_minor,
					                                 counted_at)
					values (?, ?, ?, ?, ?, 1, 100, 100, now())""", count, schoolId, session, cashier, cashier);
			this.jdbc.update("update cash_sessions set status = 'CLOSED' where id = ?", session);
			assertRefused("cash_session_counts", "update cash_session_counts set counted_minor = 1 where id = ?", count);
			assertRefused("cash_session_counts", "delete from cash_session_counts where id = ?", count);
			// signed off only by a decision on the closing
			assertRefused("cash_sessions", "update cash_sessions set status = 'SIGNED_OFF' where id = ?", session);
			this.jdbc.update("update cash_session_counts set decision = 'SIGNED_OFF', decided_by = ?, decided_at = now(), "
					+ "decision_mode = 'SECOND_PERSON' where id = ?", signer, count);
			assertRefused("cash_session_counts", "update cash_session_counts set decided_by = ? where id = ?", cashier, count);
			this.jdbc.update("update cash_sessions set status = 'SIGNED_OFF' where id = ?", session);
			assertRefused("cash_sessions", "update cash_sessions set status = 'CLOSED' where id = ?", session);
			// a decided session takes no further count
			assertRefused("cash_session_counts", "insert into cash_session_counts (id, school_id, session_id, cashier_id, counted_by, attempt, "
					+ "expected_minor, counted_minor, counted_at) select uuidv7(), school_id, id, cashier_id, cashier_id, 2, 0, 0, now() "
					+ "from cash_sessions where id = ?", session);
			assertHatchRefusesUpdate("cash_session_counts", "update cash_session_counts set counted_minor = 1 where id = ?", count);
		}
		finally {
			assertThat(purge("delete from cash_session_counts where id = ?", count)).isLessThanOrEqualTo(1);
			assertThat(purge("delete from cash_sessions where id = ?", session)).isEqualTo(1);
		}
	}

	/** t6 governance (M21a): portfolio_approvals refuses UPDATE and DELETE, and lets a retention transaction delete. */
	@Test
	void portfolioApprovalsRefuseUpdateAndDeleteButTheRetentionHatchDeletes() {
		UUID schoolId = this.personas.newSchool("Approvals ledger school");
		UUID student = this.personas.newStudent(schoolId, "Approvals Kid");
		UUID portfolio = Ids.newId();
		UUID item = Ids.newId();
		UUID id = Ids.newId();
		this.jdbc.update("insert into portfolios (id, student_id, school_id) values (?, ?, ?)", portfolio, student, schoolId);
		this.jdbc.update("""
				insert into portfolio_items (id, portfolio_id, school_id, student_id, created_by, item_type, title)
				values (?, ?, ?, ?, ?, 'TEXT', 'Ledger item')""", item, portfolio, schoolId, student, student);
		this.jdbc.update("""
				insert into portfolio_approvals (id, item_id, action, to_status, actor_id) values (?, ?, 'SUBMITTED', 'SUBMITTED', ?)""",
				id, item, student);
		try {
			assertRefused("portfolio_approvals", "update portfolio_approvals set note = 'x' where id = ?", id);
			assertRefused("portfolio_approvals", "delete from portfolio_approvals where id = ?", id);
			assertHatchRefusesUpdate("portfolio_approvals", "update portfolio_approvals set note = 'x' where id = ?", id);
		}
		finally {
			assertThat(purge("delete from portfolio_approvals where id = ?", id)).isEqualTo(1);
			this.jdbc.update("delete from portfolio_items where id = ?", item);
			this.jdbc.update("delete from portfolios where id = ?", portfolio);
		}
	}

	// t1 portfolio (M20): portfolio_collection_approvals, the history of a collection, is append-only like portfolio_approvals.
	@Test
	void portfolioCollectionApprovalsRefuseUpdateAndDeleteButTheRetentionHatchDeletes() {
		UUID schoolId = this.personas.newSchool("Collection ledger school");
		UUID student = this.personas.newStudent(schoolId, "Collection Kid");
		UUID portfolio = Ids.newId();
		UUID collection = Ids.newId();
		UUID id = Ids.newId();
		this.jdbc.update("insert into portfolios (id, student_id, school_id) values (?, ?, ?)", portfolio, student, schoolId);
		this.jdbc.update("insert into portfolio_collections (id, portfolio_id, school_id, student_id, created_by, title) values (?, ?, ?, ?, ?, 'Ledger collection')",
				collection, portfolio, schoolId, student, student);
		this.jdbc.update("insert into portfolio_collection_approvals (id, collection_id, action, to_status, actor_id) values (?, ?, 'SUBMITTED', 'SUBMITTED', ?)",
				id, collection, student);
		try {
			assertRefused("portfolio_collection_approvals", "update portfolio_collection_approvals set note = 'x' where id = ?", id);
			assertRefused("portfolio_collection_approvals", "delete from portfolio_collection_approvals where id = ?", id);
			assertHatchRefusesUpdate("portfolio_collection_approvals", "update portfolio_collection_approvals set note = 'x' where id = ?", id);
		}
		finally {
			assertThat(purge("delete from portfolio_collection_approvals where id = ?", id)).isEqualTo(1);
			this.jdbc.update("delete from portfolio_collections where id = ?", collection);
			this.jdbc.update("delete from portfolios where id = ?", portfolio);
		}
	}

	// d46 school payouts: the settlement ledger of a school refuses UPDATE, DELETE and TRUNCATE; the statement lines of a payout change only by
	// their one-time release; only a retention transaction deletes either.
	@Test
	void schoolSettlementEntriesAndPayoutLinesRefuseEditsAndOnlyTheRetentionHatchDeletes() {
		UUID school = this.personas.newSchool("Settlement ledger school");
		UUID payer = newUser();
		UUID registrar = newUser();
		UUID finance = newUser();
		UUID finance2 = newUser();
		UUID finance3 = newUser();
		UUID payment = Ids.newId();
		UUID account = Ids.newId();
		UUID payout = Ids.newId();
		UUID entry = Ids.newId();
		String currency = this.jdbc.queryForObject("select c.default_currency_code from schools s join countries c on c.code = s.country_code where s.id = ?",
				String.class, school).trim();
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, school_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
				                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'TEST_CHARGE', ?, ?, (select country_code from schools where id = ?), ?, 'SIMULATED', 1000, ?, 'SUCCEEDED', 'VERIFIED', ?, ?,
				        now() - interval '1 minute', now() + interval '1 hour', now())""", payment, Ids.newId(), school, school, payer, currency,
				"ledger_" + payment.toString().replace("-", ""), "ledger-" + payment);
		this.jdbc.update("""
				insert into school_settlement_entries (id, school_id, entry_type, amount_minor, currency_code, payment_id, occurred_at, available_at)
				values (?, ?, 'PAYMENT', 1000, ?, ?, now(), now())""", entry, school, currency, payment);
		this.jdbc.update("""
				insert into school_payout_accounts (id, school_id, bank_name, holder_name, account_envelope, account_last4, status, created_by, verified_by, verified_at)
				values (?, ?, 'Ledger bank', 'Ledger holder', 'v1.test.nonce.sealed-number-placeholder', '1234', 'VERIFIED', ?, ?, now())""", account, school,
				registrar, finance);
		this.jdbc.update("""
				insert into school_payouts (id, school_id, account_id, account_registered_by, country_code, currency_code, amount_minor, cutoff_at, line_count,
				                            created_by, created_at)
				values (?, ?, ?, ?, (select country_code from schools where id = ?), ?, 1000, now(), 1, ?, now())""", payout, school, account, registrar,
				school, currency, finance);
		this.jdbc.update("insert into school_payout_lines (payout_id, entry_id, school_id) values (?, ?, ?)", payout, entry, school);
		try {
			assertRefused("school_settlement_entries", "update school_settlement_entries set amount_minor = 5 where id = ?", entry);
			assertRefused("school_settlement_entries", "delete from school_settlement_entries where id = ?", entry);
			// the lines refer to the entries: both in one TRUNCATE, which the append-only trigger refuses
			assertTruncateRefused("school_payout_lines, school_settlement_entries");
			assertHatchRefusesUpdate("school_settlement_entries", "update school_settlement_entries set amount_minor = 5 where id = ?", entry);
			// a line is released once; nothing else changes and nothing is deleted
			assertRefused("school_payout_lines", "delete from school_payout_lines where payout_id = ?", payout);
			this.jdbc.update("update school_payout_lines set released_at = now() where payout_id = ?", payout);
			assertRefused("school_payout_lines", "update school_payout_lines set released_at = now() + interval '1 day' where payout_id = ?", payout);
			// the payout's amount never changes, and its states move only along the allowed paths
			assertThatThrownBy(() -> this.jdbc.update("update school_payouts set amount_minor = 999 where id = ?", payout))
				.hasMessageContaining("cannot be changed");
			assertThatThrownBy(() -> this.jdbc.update("update school_payouts set status = 'PAID', paid_by = ?, paid_at = now(), transfer_reference = 'X' where id = ?",
					finance, payout)).hasMessageContaining("CREATED to PAID is not allowed");
			// every payout needs two approvals: never straight from CREATED to APPROVED
			assertThatThrownBy(() -> this.jdbc.update(
					"update school_payouts set status = 'APPROVED', approved_by = ?, approved_at = now(), second_approved_by = ?, second_approved_at = now() where id = ?",
					finance, finance2, payout)).hasMessageContaining("CREATED to APPROVED is not allowed");
			// nobody who registered the account acts on a payout to it
			assertThatThrownBy(() -> this.jdbc.update("update school_payouts set status = 'UNDER_REVIEW', approved_by = ?, approved_at = now() where id = ?",
					registrar, payout)).hasMessageContaining("ck_school_payouts_not_own");
			// APPROVED needs the second approval, by somebody who is neither the creator (finance) nor the first approver (finance2)
			this.jdbc.update("update school_payouts set status = 'UNDER_REVIEW', approved_by = ?, approved_at = now() where id = ?", finance2, payout);
			assertThatThrownBy(() -> this.jdbc.update("update school_payouts set status = 'APPROVED' where id = ?", payout))
				.hasMessageContaining("ck_school_payouts_both");
			for (UUID same : List.of(finance, finance2)) {
				assertThatThrownBy(() -> this.jdbc.update(
						"update school_payouts set status = 'APPROVED', second_approved_by = ?, second_approved_at = now() where id = ?", same, payout))
					.hasMessageContaining("ck_school_payouts_second_person");
			}
			this.jdbc.update("update school_payouts set status = 'APPROVED', second_approved_by = ?, second_approved_at = now() where id = ?", finance3,
					payout);
			assertThat(purge("delete from school_payout_lines where payout_id = ?", payout)).isEqualTo(1);
			assertThat(purge("delete from school_settlement_entries where id = ?", entry)).isEqualTo(1);
		}
		finally {
			this.databaseAdmin.withoutTriggers((admin) -> {
				admin.update("delete from school_payout_lines where payout_id = ?", payout);
				admin.update("delete from school_settlement_entries where school_id = ?", school);
				admin.update("delete from school_payouts where id = ?", payout);
				admin.update("delete from school_payout_accounts where id = ?", account);
				admin.update("delete from payments where id = ?", payment);
			});
		}
	}

	// t4 tutors (M27 part B): the settlement ledger of platform invoices refuses UPDATE and DELETE like the other ledgers; only a retention
	// transaction deletes.
	@Test
	void platformInvoicePaymentsRefuseUpdateAndDeleteButTheRetentionHatchDeletes() {
		UUID user = this.personas.createUser("ledger-tutor", "ACTIVE");
		UUID plan = this.jdbc.queryForObject("select id from subscription_plans where code = 'TUTOR_PRO'", UUID.class);
		UUID price = Ids.newId();
		UUID invoice = Ids.newId();
		UUID payment = Ids.newId();
		this.jdbc.update("""
				insert into tutor_profiles (user_id, country_code, adult_confirmed_at, verification_status, verified_at) values (?, 'ET', now(), 'VERIFIED', now())""", user);
		this.jdbc.update("""
				insert into plan_prices (id, plan_id, country_code, currency_code, amount_minor, kind, effective_from, billing_period)
				values (?, ?, 'ET', 'ETB', 1000, 'STANDARD', now() - interval '9 years', 'MONTHLY')""", price, plan);
		this.jdbc.update("""
				insert into platform_invoices (id, invoice_no, subscriber_type, tutor_id, plan_id, price_id, country_code, billing_period, description, period_start,
				                               period_end, currency_code, amount_minor, standard_amount_minor, status, due_date)
				values (?, ?, 'TUTOR', ?, ?, ?, 'ET', 'MONTHLY', 'TUTOR_PRO MONTHLY', current_date, current_date + 30, 'ETB', 1000, 1000, 'ISSUED', current_date + 14)""",
				invoice, "PI-0000-" + invoice.toString().substring(24), user, plan, price);
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, merchant_reference,
				                      idempotency_key, initiated_at, expires_at)
				values (?, 'PLATFORM_INVOICE', ?, 'ET', ?, 'SIMULATED', 1000, 'ETB', ?, ?, now(), now() + interval '1 hour')""", payment, invoice, user,
				"ledger_" + payment.toString().replace("-", ""), "ledger-" + payment);
		this.jdbc.update("insert into platform_invoice_payments (payment_id, invoice_id, outcome, amount_minor, currency_code) values (?, ?, 'SURPLUS', 1000, 'ETB')",
				payment, invoice);
		try {
			assertRefused("platform_invoice_payments", "update platform_invoice_payments set outcome = 'APPLIED' where payment_id = ?", payment);
			assertRefused("platform_invoice_payments", "delete from platform_invoice_payments where payment_id = ?", payment);
			assertHatchRefusesUpdate("platform_invoice_payments", "update platform_invoice_payments set outcome = 'APPLIED' where payment_id = ?", payment);
			assertTruncateRefused("platform_invoice_payments");
			assertThat(purge("delete from platform_invoice_payments where payment_id = ?", payment)).isEqualTo(1);
		}
		finally {
			this.databaseAdmin.withoutTriggers((admin) -> {
				admin.update("delete from platform_invoice_payments where payment_id = ?", payment);
				admin.update("delete from payments where id = ?", payment);
				admin.update("delete from platform_invoices where id = ?", invoice);
				admin.update("delete from plan_prices where id = ?", price);
				admin.update("delete from tutor_profiles where user_id = ?", user);
			});
		}
	}

	// m29 payment reconciliation: a reversal is never edited; what a discrepancy found never changes and its decision is final; a settlement
	// report and its lines (no importer yet) are never edited but for a line's one-time match; only a retention transaction deletes any.
	@Test
	void paymentReversalsDiscrepanciesAndSettlementReportsRefuseEditsAndOnlyTheRetentionHatchDeletes() {
		UUID payer = newUser();
		UUID finance = newUser();
		UUID payment = Ids.newId();
		UUID reversal = Ids.newId();
		UUID discrepancy = Ids.newId();
		UUID report = Ids.newId();
		UUID line = Ids.newId();
		String country = this.jdbc.queryForObject("select country_code from schools limit 1", String.class);
		String currency = this.jdbc.queryForObject("select default_currency_code from countries where code = ?", String.class, country).trim();
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
				                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'TEST_CHARGE', ?, ?, ?, 'SIMULATED', 1000, ?, 'SUCCEEDED', 'VERIFIED', ?, ?, now() - interval '1 minute', now() + interval '1 hour',
				        now())""", payment, Ids.newId(), country, payer, currency, "recon_" + payment.toString().replace("-", ""), "recon-" + payment);
		this.jdbc.update("""
				insert into payment_discrepancies (id, payment_id, provider_code, kind, source, our_status, our_verification, our_amount_minor, our_currency_code,
				                                   provider_status, detected_at, last_seen_at)
				values (?, ?, 'SIMULATED', 'UNKNOWN_AT_PROVIDER', 'STATUS_QUERY', 'SUCCEEDED', 'VERIFIED', 1000, ?, 'NOT_FOUND', now(), now())""", discrepancy,
				payment, currency);
		this.jdbc.update("""
				insert into payment_reversals (id, payment_id, payable_type, reason_code, provider_reference, amount_minor, currency_code, reversed_by, reversed_at)
				values (?, ?, 'TEST_CHARGE', 'CHARGEBACK', 'CB-1', 1000, ?, ?, now())""", reversal, payment, currency, finance);
		this.jdbc.update("""
				insert into payment_settlement_reports (id, provider_code, file_sha256, period_from, period_to, line_count, imported_by, imported_at)
				values (?, 'SIMULATED', ?, current_date, current_date, 1, ?, now())""", report, "a".repeat(64), finance);
		this.jdbc.update("""
				insert into payment_settlement_lines (id, report_id, line_no, line_type, amount_minor, currency_code) values (?, ?, 1, 'PAYMENT', 1000, ?)""",
				line, report, currency);
		try {
			assertRefused("payment_reversals", "update payment_reversals set reason_code = 'OTHER' where id = ?", reversal);
			assertRefused("payment_reversals", "delete from payment_reversals where id = ?", reversal);
			assertTruncateRefused("payment_reversals");
			assertRefused("payment_settlement_reports", "update payment_settlement_reports set line_count = 2 where id = ?", report);
			assertRefused("payment_settlement_reports", "delete from payment_settlement_reports where id = ?", report);
			// what was found never changes; an open row counts sightings; a decision is made once
			assertRefused("payment_discrepancies", "update payment_discrepancies set provider_status = 'FAILED' where id = ?", discrepancy);
			assertRefused("payment_discrepancies", "delete from payment_discrepancies where id = ?", discrepancy);
			this.jdbc.update("update payment_discrepancies set seen_count = seen_count + 1, last_seen_at = now() where id = ?", discrepancy);
			this.jdbc.update("""
					update payment_discrepancies set status = 'IGNORED', resolution_code = 'OTHER', resolved_by = ?, resolved_at = now() where id = ?""",
					finance, discrepancy);
			assertRefused("payment_discrepancies", "update payment_discrepancies set status = 'OPEN', resolution_code = null, resolved_by = null, "
					+ "resolved_at = null where id = ?", discrepancy);
			// an AUTO_APPLIED decision is the system's, and only for a missed success
			assertThatThrownBy(() -> this.jdbc.update("""
					insert into payment_discrepancies (payment_id, provider_code, kind, source, our_status, our_verification, our_amount_minor,
					                                   our_currency_code, detected_at, last_seen_at, status, resolution_code, resolved_at)
					values (?, 'SIMULATED', 'AMOUNT_MISMATCH', 'STATUS_QUERY', 'SUCCEEDED', 'VERIFIED', 1000, ?, now(), now(), 'RESOLVED', 'AUTO_APPLIED', now())""",
					payment, currency)).hasMessageContaining("ck_payment_discrepancies_auto");
			// a line is matched once; nothing else changes
			this.jdbc.update("update payment_settlement_lines set payment_id = ?, match_status = 'MATCHED' where id = ?", payment, line);
			assertRefused("payment_settlement_lines", "update payment_settlement_lines set match_status = 'DISCREPANCY' where id = ?", line);
			assertHatchRefusesUpdate("payment_reversals", "update payment_reversals set reason_code = 'OTHER' where id = ?", reversal);
			// a REVERSED payment needs its reversal row (this one has it)
			this.jdbc.update("update payments set status = 'REVERSED' where id = ?", payment);
			assertThat(purge("delete from payment_discrepancies where id = ?", discrepancy)).isEqualTo(1);
			assertThat(purge("delete from payment_settlement_lines where id = ?", line)).isEqualTo(1);
			assertThat(purge("delete from payment_settlement_reports where id = ?", report)).isEqualTo(1);
		}
		finally {
			this.databaseAdmin.withoutTriggers((admin) -> {
				admin.update("delete from payment_settlement_lines where id = ?", line);
				admin.update("delete from payment_settlement_reports where id = ?", report);
				admin.update("delete from payment_discrepancies where payment_id = ?", payment);
				admin.update("delete from payment_reversals where payment_id = ?", payment);
				admin.update("delete from payments where id = ?", payment);
			});
		}
	}

}

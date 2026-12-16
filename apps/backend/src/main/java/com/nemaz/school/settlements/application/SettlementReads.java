package com.nemaz.school.settlements.application;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.common.text.CsvCells;
import com.nemaz.school.settlements.application.SettlementModels.AccountStatus;
import com.nemaz.school.settlements.application.SettlementModels.BalanceView;
import com.nemaz.school.settlements.application.SettlementModels.EntryType;
import com.nemaz.school.settlements.application.SettlementModels.EntryView;
import com.nemaz.school.settlements.application.SettlementModels.LineView;
import com.nemaz.school.settlements.application.SettlementModels.OverviewView;
import com.nemaz.school.settlements.application.SettlementModels.PayoutStatus;
import com.nemaz.school.settlements.application.SettlementModels.PayoutView;
import com.nemaz.school.system.RateLimiter;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the school and platform finance read of the settlement (D46).
 * <ul>
 * <li><b>The school</b> ({@code school.fees.manage} at the school; 404 for who cannot see it, 403 for a member without it; then 403
 * {@code settlement.disabled} while school payouts are off for its country, except the overview, which then says {@code enabled: false} and
 * nothing else): its balance in the currency of its country, its ledger, its payouts with their statements (payment ids, dates, amounts and
 * receipt numbers) and a statement as CSV. Never who in platform finance acted.</li>
 * <li><b>Platform finance</b>: the balance of every school with a ledger, per currency, and its CSV (audited, rate limited, failing closed;
 * no account number, no name of a person).</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class SettlementReads {

	private static final String RATE_CODE = "settlement.rate_limited";

	private final JdbcClient jdbc;

	private final SchoolGate gate;

	private final SettlementSettings settings;

	private final SettlementLedger ledger;

	private final SchoolPayoutAccounts accounts;

	private final SchoolPayouts payouts;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final MessageSource messages;

	private final Clock clock;

	SettlementReads(JdbcClient jdbc, SchoolGate gate, SettlementSettings settings, SettlementLedger ledger, SchoolPayoutAccounts accounts,
			SchoolPayouts payouts, RateLimiter limiter, AuditLog audit, MessageSource messages, Clock clock) {
		this.jdbc = jdbc;
		this.gate = gate;
		this.settings = settings;
		this.ledger = ledger;
		this.accounts = accounts;
		this.payouts = payouts;
		this.limiter = limiter;
		this.audit = audit;
		this.messages = messages;
		this.clock = clock;
	}

	/** The gate of every school read: the permission at the school, then the switch of its country. */
	private void requireSchool(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_FEES_MANAGE);
		this.settings.requireEnabled(schoolId);
	}

	// --- the school ----------------------------------------------------------------------------------

	public OverviewView overview(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_FEES_MANAGE);
		if (!this.settings.enabledFor(schoolId)) {
			return new OverviewView(false, schoolId, null, null, null, null, null, null, null, null, null, null);
		}
		String currency = this.settings.currencyOf(schoolId);
		SettlementLedger.Balance b = this.ledger.balance(schoolId, currency, this.clock.instant());
		record Open(UUID id, PayoutStatus status, long amount) {
		}
		Open open = this.jdbc.sql("""
				select id, status, amount_minor from school_payouts where school_id = :s and status in ('CREATED', 'UNDER_REVIEW', 'APPROVED')""")
			.param("s", schoolId)
			.query((rs, i) -> new Open(Rows.uuid(rs, "id"), PayoutStatus.valueOf(rs.getString("status")), rs.getLong("amount_minor")))
			.optional()
			.orElse(null);
		return new OverviewView(true, schoolId, currency, this.settings.holdDays(schoolId), b.pending(), b.available(),
				(open == null) ? 0L : open.amount(), b.payableNow(), b.paidOut(), this.accounts.liveOf(schoolId).orElse(null),
				(open == null) ? null : open.id(), (open == null) ? null : open.status());
	}

	/** The school's ledger, newest first (keyset). */
	public CursorPage<EntryView> entries(CurrentUser user, UUID schoolId, String cursor, Integer limit) {
		requireSchool(user, schoolId);
		int n = Cursors.clampLimit(limit);
		Instant at = null;
		UUID after = null;
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				at = Instant.parse(parts.get(0));
				after = UUID.fromString(parts.get(1));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		record Keyed(EntryView view, Instant createdAt) {
		}
		List<Keyed> rows = this.jdbc.sql("""
				select e.id, e.entry_type, e.amount_minor, e.currency_code, e.payment_id, e.payout_id, e.cost_bps, e.occurred_at, e.available_at, e.created_at,
				       (select r.receipt_no from receipts r where r.payment_id = e.payment_id) as receipt_no
				  from school_settlement_entries e
				 where e.school_id = :s and (cast(:at as timestamptz) is null or (e.created_at, e.id) < (:at, :after))
				 order by e.created_at desc, e.id desc limit :n""")
			.param("s", schoolId)
			.param("at", SettlementLedger.ts(at))
			.param("after", after)
			.param("n", n + 1)
			.query((rs, i) -> new Keyed(new EntryView(Rows.uuid(rs, "id"), EntryType.valueOf(rs.getString("entry_type")), rs.getLong("amount_minor"),
					rs.getString("currency_code").trim(), Rows.uuid(rs, "payment_id"), rs.getString("receipt_no"), Rows.uuid(rs, "payout_id"),
					Rows.integer(rs, "cost_bps"), Rows.instant(rs, "occurred_at"), Rows.instant(rs, "available_at")), Rows.instant(rs, "created_at")))
			.list();
		return CursorPage.fromOverfetch(rows, n, (k) -> Cursors.encode(k.createdAt().toString(), k.view().id().toString())).map(Keyed::view);
	}

	public CursorPage<PayoutView> schoolPayouts(CurrentUser user, UUID schoolId, String cursor, Integer limit) {
		requireSchool(user, schoolId);
		return this.payouts.list(null, schoolId, cursor, limit, true);
	}

	private SchoolPayouts.Row schoolPayout(UUID schoolId, UUID payoutId) {
		SchoolPayouts.Row r = this.payouts.find(payoutId);
		if (!r.schoolId().equals(schoolId)) {
			throw ApiException.notFound("settlement.payout_not_found");
		}
		return r;
	}

	public PayoutView schoolPayout(CurrentUser user, UUID schoolId, UUID payoutId) {
		requireSchool(user, schoolId);
		return SchoolPayouts.schoolView(schoolPayout(schoolId, payoutId));
	}

	public CursorPage<LineView> schoolPayoutLines(CurrentUser user, UUID schoolId, UUID payoutId, String cursor, Integer limit) {
		requireSchool(user, schoolId);
		schoolPayout(schoolId, payoutId);
		return this.payouts.lines(payoutId, cursor, limit);
	}

	/** A payout's statement as CSV (audited, rate limited, failing closed): one line per entry, no name. */
	@Transactional
	public ExportFile statementCsv(CurrentUser user, UUID schoolId, UUID payoutId) {
		requireSchool(user, schoolId);
		this.limiter.consume("settlement-export", user.userId().toString(), 20, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		SchoolPayouts.Row payout = schoolPayout(schoolId, payoutId);
		Csv csv = new Csv(List.of("payment", "receipt", "type", "occurred", "available", "amount", "currency"));
		List<LineView> lines = this.payouts.allLines(payoutId);
		for (LineView l : lines) {
			csv.row((l.paymentId() == null) ? "" : l.paymentId().toString(), CsvCells.safe(l.receiptNumber()), csv.code(l.entryType().name()),
					l.occurredAt().toString(), l.availableAt().toString(), csv.amount(l.amountMinor(), l.currencyCode()), l.currencyCode());
		}
		this.audit.record(AuditEntry.of("settlements.statement.export", AuditOutcome.SUCCESS)
			.target("school_payout", payout.id())
			.school(schoolId)
			.metadata("rows", lines.size()));
		return new ExportFile(csv.bytes(), "payout-statement-" + payout.id() + ".csv");
	}

	// --- platform finance ----------------------------------------------------------------------------

	private static final String BALANCES = """
			with b as (
			  select e.school_id, e.currency_code,
			         coalesce(sum(e.amount_minor) filter (where e.available_at > :now), 0) as pending,
			         coalesce(sum(e.amount_minor) filter (where e.available_at <= :now), 0) as available,
			         coalesce(sum(e.amount_minor) filter (where e.available_at <= :now and e.entry_type in (:side)
			                   and not exists (select 1 from school_payout_lines l where l.entry_id = e.id and l.released_at is null)), 0) as payable
			    from school_settlement_entries e
			   where (cast(:school as uuid) is null or e.school_id = :school) and (cast(:cur as text) is null or e.currency_code = :cur)
			     and (cast(:after as uuid) is null or (e.school_id, e.currency_code) > (:after, :afterCur))
			   group by e.school_id, e.currency_code)
			select b.*, s.name as school_name, s.country_code, a.status as account_status, p.id as payout_id, p.status as payout_status,
			       coalesce(p.amount_minor, 0) as in_payout
			  from b join schools s on s.id = b.school_id
			  left join school_payout_accounts a on a.school_id = b.school_id and a.replaced_at is null
			  left join school_payouts p on p.school_id = b.school_id and p.status in ('CREATED', 'UNDER_REVIEW', 'APPROVED')
			                            and p.currency_code = b.currency_code
			 where (not :owing or b.available > 0 or b.payable > 0)
			 order by b.school_id, b.currency_code""";

	private List<BalanceView> balanceRows(UUID schoolId, String currency, boolean owing, UUID after, String afterCurrency, Integer limit) {
		var spec = this.jdbc.sql(BALANCES + ((limit == null) ? "" : " limit :n"))
			.param("now", SettlementLedger.ts(this.clock.instant()))
			.param("side", SettlementLedger.PAYMENT_SIDE)
			.param("school", schoolId)
			.param("cur", currency)
			.param("after", after)
			.param("afterCur", (afterCurrency == null) ? "" : afterCurrency)
			.param("owing", owing);
		if (limit != null) {
			spec = spec.param("n", limit);
		}
		return spec.query((rs, i) -> new BalanceView(Rows.uuid(rs, "school_id"), rs.getString("school_name"), rs.getString("country_code").trim(),
				rs.getString("currency_code").trim(), rs.getLong("pending"), rs.getLong("available"), rs.getLong("payable"), rs.getLong("in_payout"),
				(rs.getString("account_status") == null) ? null : AccountStatus.valueOf(rs.getString("account_status")), Rows.uuid(rs, "payout_id"),
				(rs.getString("payout_status") == null) ? null : PayoutStatus.valueOf(rs.getString("payout_status"))))
			.list();
	}

	/** Every school with a settlement ledger, per currency (keyset on school and currency); {@code owing}: only those with money to pay. */
	public CursorPage<BalanceView> balances(UUID schoolId, String currency, Boolean owing, String cursor, Integer limit) {
		int n = Cursors.clampLimit(limit);
		UUID after = null;
		String afterCurrency = null;
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				after = UUID.fromString(parts.get(0));
				afterCurrency = parts.get(1);
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<BalanceView> rows = balanceRows(schoolId, currency, Boolean.TRUE.equals(owing), after, afterCurrency, n + 1);
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.schoolId().toString(), v.currencyCode()));
	}

	/** The balances as CSV for platform finance (audited, rate limited, failing closed; at most 50,000 rows). */
	@Transactional
	public ExportFile balancesCsv(CurrentUser user, Boolean owing) {
		this.limiter.consume("settlement-export", user.userId().toString(), 20, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		List<BalanceView> rows = balanceRows(null, null, Boolean.TRUE.equals(owing), null, null, 50_001);
		if (rows.size() > 50_000) {
			throw ApiException.unprocessable("settlement.export_too_large");
		}
		Csv csv = new Csv(List.of("school", "schoolName", "country", "currency", "pending", "available", "payable", "inPayout", "account"));
		for (BalanceView b : rows) {
			csv.row(b.schoolId().toString(), CsvCells.safe(b.schoolName()), b.countryCode(), b.currencyCode(), csv.amount(b.pendingMinor(), b.currencyCode()),
					csv.amount(b.availableMinor(), b.currencyCode()), csv.amount(b.payableNowMinor(), b.currencyCode()),
					csv.amount(b.inOpenPayoutMinor(), b.currencyCode()), (b.accountStatus() == null) ? "" : csv.code(b.accountStatus().name()));
		}
		this.audit.record(AuditEntry.of("settlements.balances.export", AuditOutcome.SUCCESS)
			.metadata("rows", rows.size())
			.metadata("owing", Boolean.TRUE.equals(owing)));
		return new ExportFile(csv.bytes(), "school-settlement-balances.csv");
	}

	// --- CSV -----------------------------------------------------------------------------------------

	/** A downloaded file: its bytes and a name without a person's or a school's name. */
	public record ExportFile(byte[] content, String filename) {
	}

	/** One file being written, in the caller's language: UTF-8 with a byte order mark, CRLF, formulas neutralized. */
	private final class Csv {

		private final Locale locale = LocaleContextHolder.getLocale();

		private final Map<String, Integer> minorUnits = new HashMap<>();

		private final StringWriter out = new StringWriter();

		private final CSVPrinter printer;

		Csv(List<String> columns) {
			SettlementReads.this.jdbc.sql("select code, minor_units from currencies")
				.query((rs, i) -> this.minorUnits.put(rs.getString("code").trim(), rs.getInt("minor_units")))
				.list();
			this.out.write('﻿');
			try {
				this.printer = new CSVPrinter(this.out, CSVFormat.DEFAULT);
				List<String> header = new ArrayList<>();
				columns.forEach((c) -> header.add(message("settlement.csv." + c)));
				this.printer.printRecord(header);
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
		}

		String code(Object code) {
			return message("settlement.csv.value." + code);
		}

		String amount(long minor, String currency) {
			return BigDecimal.valueOf(minor, this.minorUnits.getOrDefault(currency, 2)).toPlainString();
		}

		void row(Object... cells) {
			try {
				this.printer.printRecord(cells);
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
		}

		byte[] bytes() {
			return this.out.toString().getBytes(StandardCharsets.UTF_8);
		}

		private String message(String key) {
			return SettlementReads.this.messages.getMessage(key, null, this.locale);
		}

	}

}

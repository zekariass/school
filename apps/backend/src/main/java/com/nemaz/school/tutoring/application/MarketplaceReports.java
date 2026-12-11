package com.nemaz.school.tutoring.application;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

import com.nemaz.school.analytics.MarketplaceFigures;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.CsvCells;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tutoring.application.ReportModels.ClassroomLine;
import com.nemaz.school.tutoring.application.ReportModels.CountLine;
import com.nemaz.school.tutoring.application.ReportModels.DeliveryMode;
import com.nemaz.school.tutoring.application.ReportModels.MoneyLine;
import com.nemaz.school.tutoring.application.ReportModels.Report;
import com.nemaz.school.tutoring.application.ReportModels.TeachingType;
import com.nemaz.school.tutors.TutorListingFigures;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The marketplace's finance and operations report (M49, docs/Tutor_Marketplace.md section 10; {@code platform.tutoring.finance}):
 * <ul>
 * <li><b>Counts</b> (tutors registered, trials, paid runs, runs by status, bookings and enrolments paid, weekly times published, home
 * requests, classroom seconds) come from the analytics module's daily aggregates per country ({@link MarketplaceFigures}, D44: no
 * person-level rows), through yesterday; visible listings are counted live by the directory's one definition.</li>
 * <li><b>Money</b> is summed live in SQL from the ledgers and tables (payments, {@code tutor_wallet_entries}, {@code tutoring_refunds},
 * {@code tutor_payout_requests}, {@code classroom_usage}), per currency: never a row about a person, never an export of one.
 * Commission is net of reversals; the provider's cost is converted with the configured exchange rate (never a constant: without a rate
 * the cost and the contribution are null); the processing cost is the setting's estimate while no fee data exists;
 * contribution = commission − provider cost − processing cost.</li>
 * <li>Every read is rate limited (fails closed) and audited with the filters only; the CSV export the same.</li>
 * </ul>
 * Dates are calendar days of the country's zone (UTC across countries); at most 366 days.
 */
@Service
@Transactional(readOnly = true)
public class MarketplaceReports {

	private static final String RATE_CODE = "tutoring.rate_limited";

	private static final int MAX_DAYS = 366;

	private final JdbcClient jdbc;

	private final MarketplaceFigures figures;

	private final TutorListingFigures listings;

	private final SettingsService settings;

	private final CountryResolver countries;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	MarketplaceReports(JdbcClient jdbc, MarketplaceFigures figures, TutorListingFigures listings, SettingsService settings, CountryResolver countries,
			RateLimiter limiter, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.figures = figures;
		this.listings = listings;
		this.settings = settings;
		this.countries = countries;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	/** The filters of one report. */
	public record Filter(LocalDate from, LocalDate to, String countryCode, TeachingType teachingType, DeliveryMode deliveryMode) {
	}

	@Transactional
	public Report read(CurrentUser user, Filter filter) {
		this.limiter.consume("tutoring-report", user.userId().toString(), 120, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Report report = build(filter);
		audited("tutoring.report.read", filter);
		return report;
	}

	@Transactional
	public String csv(CurrentUser user, Filter filter) {
		this.limiter.consume("tutoring-report-export", user.userId().toString(), 20, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Report report = build(filter);
		audited("tutoring.report.export", filter);
		return toCsv(report);
	}

	private void audited(String action, Filter f) {
		AuditEntry entry = AuditEntry.of(action, AuditOutcome.SUCCESS).metadata("from", f.from().toString()).metadata("to", f.to().toString());
		if (f.countryCode() != null) {
			entry = entry.metadata("country", f.countryCode());
		}
		if (f.teachingType() != null) {
			entry = entry.metadata("teachingType", f.teachingType().name());
		}
		if (f.deliveryMode() != null) {
			entry = entry.metadata("deliveryMode", f.deliveryMode().name());
		}
		this.audit.record(entry);
	}

	// --- building ------------------------------------------------------------------------------------

	/** The report (also what tests compare with fixtures). */
	public Report build(Filter f) {
		if (f.from() == null || f.to() == null || f.to().isBefore(f.from()) || ChronoUnit.DAYS.between(f.from(), f.to()) >= MAX_DAYS) {
			throw ApiException.badRequest("tutoring.report_range_invalid");
		}
		if (f.countryCode() != null && !this.jdbc.sql("select exists (select 1 from countries where code = :c)").param("c", f.countryCode())
			.query(Boolean.class).single()) {
			throw ApiException.badRequest("tutoring.country_unknown");
		}
		ZoneId zone = (f.countryCode() == null) ? ZoneOffset.UTC : this.countries.forCountry(f.countryCode()).zone();
		Instant a = f.from().atStartOfDay(zone).toInstant();
		Instant b = f.to().plusDays(1).atStartOfDay(zone).toInstant();
		boolean money = f.deliveryMode() != DeliveryMode.HOME;
		long visible = this.listings.visibleListings(f.countryCode()).values().stream().mapToLong(Long::longValue).sum();
		return new Report(f.from(), f.to(), f.countryCode(), f.teachingType(), f.deliveryMode(), this.clock.instant(), visible, counts(f), money ? money(f, a, b) : List.of(),
				classroom(f, a, b, money), processingBps(f.countryCode()));
	}

	/** Whether a dimension code is inside the teaching type and delivery mode asked for (a figure without one always is). */
	static boolean matches(String dimension, TeachingType teaching, DeliveryMode mode) {
		if (dimension == null || dimension.isEmpty() || !dimension.contains("_")) {
			return true;
		}
		String[] parts = dimension.split("_", 2);
		if (!parts[0].equals("INDIVIDUAL") && !parts[0].equals("GROUP")) {
			return true;
		}
		if (teaching != null && !parts[0].equals(teaching.name())) {
			return false;
		}
		if (mode != null) {
			// classroom media (VIDEO, AUDIO) is online by nature
			String m = (parts[1].equals("VIDEO") || parts[1].equals("AUDIO")) ? "ONLINE" : parts[1];
			return m.equals(mode.name());
		}
		return true;
	}

	private List<CountLine> counts(Filter f) {
		Map<String, String> described = this.figures.metricDescriptions();
		List<CountLine> out = new ArrayList<>();
		for (MarketplaceFigures.Figure fig : this.figures.figures(f.from(), f.to(), f.countryCode())) {
			if (matches(fig.dimension(), f.teachingType(), f.deliveryMode())) {
				out.add(new CountLine(fig.metric(), fig.dimension(), fig.count(), fig.sum(), described.get(fig.metric())));
			}
		}
		return out;
	}

	private static String teachingSql(TeachingType t, String bookingCol, String enrolmentCol) {
		if (t == TeachingType.INDIVIDUAL) {
			return " and " + bookingCol + " is not null";
		}
		if (t == TeachingType.GROUP) {
			return " and " + enrolmentCol + " is not null";
		}
		return "";
	}

	private static final class Acc {

		long paymentsCount;

		long paymentsMinor;

		long commission;

		long accrued;

		long pending;

		long available;

		long paidCount;

		long paidMinor;

		long pendingCount;

		long pendingMinor;

		long refundsCount;

		long refundsMinor;

		long refundsRecorded;

		long costMicro;

		long reconciledMicro;

		long processingMinor;

	}

	private List<MoneyLine> money(Filter f, Instant a, Instant b) {
		Map<String, Acc> by = new TreeMap<>();
		String c = f.countryCode();
		Timestamp ta = Timestamp.from(a);
		Timestamp tb = Timestamp.from(b);
		String types = (f.teachingType() == TeachingType.INDIVIDUAL) ? "('TUTORING_BOOKING')"
				: (f.teachingType() == TeachingType.GROUP) ? "('GROUP_ENROLMENT')" : "('TUTORING_BOOKING', 'GROUP_ENROLMENT')";
		// family payments: verified money received (a booking or enrolment counted once), with the processing estimate per country
		this.jdbc.sql("select country_code, currency_code, count(distinct payable_id) as n, sum(amount_minor) as total from payments where payable_type in "
				+ types + """
				 and status in ('SUCCEEDED', 'REVERSED') and completed_at >= :a and completed_at < :b and (cast(:c as text) is null or country_code = :c)
				 group by country_code, currency_code""")
			.param("a", ta)
			.param("b", tb)
			.param("c", c)
			.query((rs, i) -> {
				Acc acc = by.computeIfAbsent(rs.getString("currency_code").trim(), (k) -> new Acc());
				long total = rs.getLong("total");
				acc.paymentsCount += rs.getLong("n");
				acc.paymentsMinor += total;
				acc.processingMinor += ratio(total, processingBps(rs.getString("country_code").trim()), 10_000);
				return null;
			})
			.list();
		// the ledger: commission (net), earnings accrued in the range (typed); balances at the end of the range and payouts (not typed)
		String typed = teachingSql(f.teachingType(), "w.booking_id", "w.group_enrolment_id");
		this.jdbc.sql("""
				with w as (
				  select w.entry_type, w.amount_minor, w.currency_code, w.from_released, w.created_at, w.booking_id, w.group_enrolment_id
				    from tutor_wallet_entries w
				    left join tutoring_bookings bk on bk.id = w.booking_id
				    left join tutoring_group_enrolments en on en.id = w.group_enrolment_id
				    left join tutor_payout_requests pr on pr.id = w.payout_request_id
				   where w.created_at < :b and (cast(:c as text) is null or coalesce(bk.country_code, en.country_code, pr.country_code) = :c))
				select currency_code,
				       coalesce(sum(amount_minor) filter (where entry_type = 'COMMISSION' and created_at >= :a""" + typed + """
				), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'COMMISSION_REVERSAL' and created_at >= :a""" + typed + """
				), 0) as commission,
				       coalesce(sum(amount_minor) filter (where entry_type = 'EARNING_PENDING' and created_at >= :a""" + typed + """
				), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'REVERSAL' and created_at >= :a""" + typed + """
				), 0) as accrued,
				       coalesce(sum(amount_minor) filter (where entry_type = 'EARNING_PENDING'), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'EARNING_RELEASED'), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'REVERSAL' and not from_released), 0) as pending,
				       coalesce(sum(amount_minor) filter (where entry_type = 'EARNING_RELEASED'), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'REVERSAL' and from_released), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'PAYOUT'), 0)
				     + coalesce(sum(amount_minor) filter (where entry_type = 'PAYOUT_RETURNED'), 0) as available,
				       count(*) filter (where entry_type = 'PAYOUT' and created_at >= :a)
				       as paid_n,
				       coalesce(sum(amount_minor) filter (where entry_type = 'PAYOUT' and created_at >= :a), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'PAYOUT_RETURNED' and created_at >= :a), 0) as paid
				  from w group by currency_code""")
			.param("a", ta)
			.param("b", tb)
			.param("c", c)
			.query((rs, i) -> {
				Acc acc = by.computeIfAbsent(rs.getString("currency_code").trim(), (k) -> new Acc());
				acc.commission = rs.getLong("commission");
				acc.accrued = rs.getLong("accrued");
				acc.pending = rs.getLong("pending");
				acc.available = rs.getLong("available");
				acc.paidCount = rs.getLong("paid_n");
				acc.paidMinor = rs.getLong("paid");
				return null;
			})
			.list();
		// payouts open now
		this.jdbc.sql("""
				select currency_code, count(*) as n, sum(amount_minor) as total from tutor_payout_requests
				 where status in ('REQUESTED', 'UNDER_REVIEW', 'APPROVED') and (cast(:c as text) is null or country_code = :c) group by currency_code""")
			.param("c", c)
			.query((rs, i) -> {
				Acc acc = by.computeIfAbsent(rs.getString("currency_code").trim(), (k) -> new Acc());
				acc.pendingCount = rs.getLong("n");
				acc.pendingMinor = rs.getLong("total");
				return null;
			})
			.list();
		// refunds decided in the range (and those recorded in it)
		String refundTyped = teachingSql(f.teachingType(), "r.booking_id", "r.group_enrolment_id");
		this.jdbc.sql("""
				select r.currency_code,
				       count(*) filter (where r.approved_at >= :a and r.approved_at < :b) as n,
				       coalesce(sum(r.amount_minor) filter (where r.approved_at >= :a and r.approved_at < :b), 0) as total,
				       coalesce(sum(r.amount_minor) filter (where r.status = 'RECORDED' and r.recorded_at >= :a and r.recorded_at < :b), 0) as recorded
				  from tutoring_refunds r
				  left join tutoring_bookings bk on bk.id = r.booking_id
				  left join tutoring_group_enrolments en on en.id = r.group_enrolment_id
				 where (cast(:c as text) is null or coalesce(bk.country_code, en.country_code) = :c)""" + refundTyped + """
				 \sgroup by r.currency_code""")
			.param("a", ta)
			.param("b", tb)
			.param("c", c)
			.query((rs, i) -> {
				Acc acc = by.computeIfAbsent(rs.getString("currency_code").trim(), (k) -> new Acc());
				acc.refundsCount = rs.getLong("n");
				acc.refundsMinor = rs.getLong("total");
				acc.refundsRecorded = rs.getLong("recorded");
				return null;
			})
			.list();
		// the provider's cost of the range's rooms, in the currency of the lessons they served
		for (CostRow row : costs(f, ta, tb)) {
			Acc acc = by.computeIfAbsent(row.currency(), (k) -> new Acc());
			acc.costMicro += row.estimated();
			acc.reconciledMicro += row.reconciled();
		}
		List<MoneyLine> out = new ArrayList<>();
		for (Map.Entry<String, Acc> e : by.entrySet()) {
			String currency = e.getKey();
			Acc acc = e.getValue();
			Optional<BigDecimal> fx = exchangeRate(currency);
			int units = minorUnits(currency);
			Long cost;
			Long reconciled;
			try {
				cost = fx.map((rate) -> microToMinor(acc.costMicro, rate, units)).orElse(null);
				reconciled = fx.map((rate) -> microToMinor(acc.reconciledMicro, rate, units)).orElse(null);
			}
			catch (ArithmeticException ex) {
				// an absurd exchange rate: the cost does not fit a number, so no figure is invented
				throw ApiException.unprocessable("tutoring.report_cost_overflow");
			}
			Long contribution = (cost == null) ? null : acc.commission - cost - acc.processingMinor;
			out.add(new MoneyLine(currency, acc.paymentsCount, acc.paymentsMinor, acc.commission, acc.accrued, acc.pending, acc.available, acc.paidCount,
					acc.paidMinor, acc.pendingCount, acc.pendingMinor, acc.refundsCount, acc.refundsMinor, acc.refundsRecorded, cost, reconciled,
					acc.processingMinor, contribution, fx.orElse(null)));
		}
		return out;
	}

	private record CostRow(String currency, long estimated, long reconciled) {
	}

	private List<CostRow> costs(Filter f, Timestamp a, Timestamp b) {
		String owners = (f.teachingType() == TeachingType.INDIVIDUAL) ? "('TUTORING_BOOKING')"
				: (f.teachingType() == TeachingType.GROUP) ? "('GROUP_SESSION')" : "('TUTORING_BOOKING', 'GROUP_SESSION')";
		return this.jdbc.sql("""
				select coalesce(bk.currency_code, sc.currency_code) as currency_code,
				       coalesce(sum(cu.estimated_cost_micro_usd), 0) as estimated,
				       coalesce(sum(cu.estimated_cost_micro_usd) filter (where cu.reconciled), 0) as reconciled
				  from classroom_usage cu
				  join classroom_rooms r on r.id = cu.room_id
				  left join tutoring_bookings bk on r.owner_type = 'TUTORING_BOOKING' and bk.id = r.owner_id
				  left join tutoring_group_sessions gs on r.owner_type = 'GROUP_SESSION' and gs.id = r.owner_id
				  left join tutoring_group_sections sc on sc.id = gs.section_id
				 where r.owner_type in\s""" + owners + """
				   and r.created_at >= :a and r.created_at < :b
				   and (cast(:c as text) is null or coalesce(bk.country_code, sc.country_code) = :c)
				   and coalesce(bk.currency_code, sc.currency_code) is not null
				 group by 1""")
			.param("a", a)
			.param("b", b)
			.param("c", f.countryCode())
			.query((rs, i) -> new CostRow(rs.getString("currency_code").trim(), rs.getLong("estimated"), rs.getLong("reconciled")))
			.list();
	}

	private ClassroomLine classroom(Filter f, Instant a, Instant b, boolean online) {
		long estimated = 0;
		long reconciled = 0;
		if (online) {
			for (CostRow row : costs(f, Timestamp.from(a), Timestamp.from(b))) {
				estimated += row.estimated();
				reconciled += row.reconciled();
			}
		}
		return new ClassroomLine(costCurrency(), estimated, reconciled, setting("classroom.cost.included_minutes_video"),
				setting("classroom.cost.included_minutes_audio"));
	}

	// --- settings and arithmetic ------------------------------------------------------------------------

	int processingBps(String country) {
		SettingScope scope = (country == null) ? SettingScope.platform() : SettingScope.country(country);
		return this.settings.getInt("tutoring.processing_cost_bps", scope).orElse(0);
	}

	private long setting(String key) {
		return this.settings.getObject(key, SettingScope.platform(), Long.class).orElse(0L);
	}

	private String costCurrency() {
		return this.settings.getString("classroom.cost.currency", SettingScope.platform()).orElse("");
	}

	/** Units of {@code currency} for one unit of the cost currency: 1 for itself, the configured rate otherwise, empty without one. */
	Optional<BigDecimal> exchangeRate(String currency) {
		if (currency.equals(costCurrency())) {
			return Optional.of(BigDecimal.ONE);
		}
		try {
			return this.settings.getObject("classroom.cost.fx." + currency, SettingScope.platform(), BigDecimal.class).filter((r) -> r.signum() > 0);
		}
		catch (ApiException ex) {
			return Optional.empty();
		}
	}

	private int minorUnits(String currency) {
		return this.jdbc.sql("select minor_units from currencies where code = :c").param("c", currency).query(Integer.class).optional().orElse(2);
	}

	/** Millionths of the cost currency to minor units of the lesson's currency: micro × rate × 10^units / 10^6, half up. */
	static long microToMinor(long micro, BigDecimal rate, int minorUnits) {
		return new BigDecimal(BigInteger.valueOf(micro)).multiply(rate).movePointRight(minorUnits).movePointLeft(6).setScale(0, RoundingMode.HALF_UP)
			.longValueExact();
	}

	/** {@code amount × numerator / denominator}, half up, in integers. */
	static long ratio(long amount, long numerator, long denominator) {
		return BigInteger.valueOf(amount).multiply(BigInteger.valueOf(numerator)).add(BigInteger.valueOf(denominator / 2))
			.divide(BigInteger.valueOf(denominator)).longValueExact();
	}

	// --- CSV -----------------------------------------------------------------------------------------

	static String toCsv(Report r) {
		StringBuilder out = new StringBuilder("section,metric,dimension,currency,value\n");
		line(out, "range", "from", "", "", r.from().toString());
		line(out, "range", "to", "", "", r.to().toString());
		line(out, "range", "country", "", "", (r.countryCode() == null) ? "ALL" : r.countryCode());
		line(out, "range", "teachingType", "", "", (r.teachingType() == null) ? "ALL" : r.teachingType().name());
		line(out, "range", "deliveryMode", "", "", (r.deliveryMode() == null) ? "ALL" : r.deliveryMode().name());
		line(out, "listings", "visible", "", "", Long.toString(r.visibleListings()));
		for (CountLine c : r.counts()) {
			line(out, "counts", c.metric(), c.dimension(), "", Long.toString(c.count()));
			if (c.sum() != null) {
				line(out, "counts", c.metric() + ".sum", c.dimension(), "", Long.toString(c.sum()));
			}
		}
		for (MoneyLine m : r.money()) {
			TreeMap<String, Object> values = new TreeMap<>();
			values.put("familyPaymentsCount", m.familyPaymentsCount());
			values.put("familyPaymentsMinor", m.familyPaymentsMinor());
			values.put("commissionMinor", m.commissionMinor());
			values.put("earningsAccruedMinor", m.earningsAccruedMinor());
			values.put("tutorPendingMinor", m.tutorPendingMinor());
			values.put("tutorAvailableMinor", m.tutorAvailableMinor());
			values.put("payoutsPaidCount", m.payoutsPaidCount());
			values.put("payoutsPaidMinor", m.payoutsPaidMinor());
			values.put("payoutsPendingCount", m.payoutsPendingCount());
			values.put("payoutsPendingMinor", m.payoutsPendingMinor());
			values.put("refundsCount", m.refundsCount());
			values.put("refundsMinor", m.refundsMinor());
			values.put("refundsRecordedMinor", m.refundsRecordedMinor());
			values.put("providerCostEstimatedMinor", m.providerCostEstimatedMinor());
			values.put("providerCostReconciledMinor", m.providerCostReconciledMinor());
			values.put("processingCostMinor", m.processingCostMinor());
			values.put("contributionMinor", m.contributionMinor());
			for (String key : new TreeSet<>(values.keySet())) {
				Object v = values.get(key);
				line(out, "money", key, "", m.currencyCode(), (v == null) ? "" : v.toString());
			}
		}
		line(out, "classroom", "estimatedCostMicro", "", r.classroom().costCurrency(), Long.toString(r.classroom().estimatedCostMicro()));
		line(out, "classroom", "reconciledCostMicro", "", r.classroom().costCurrency(), Long.toString(r.classroom().reconciledCostMicro()));
		return out.toString();
	}

	private static void line(StringBuilder out, String section, String metric, String dimension, String currency, String value) {
		out.append(CsvCells.safe(section)).append(',').append(CsvCells.safe(metric)).append(',').append(CsvCells.safe((dimension == null) ? "" : dimension))
			.append(',').append(CsvCells.safe(currency)).append(',').append(CsvCells.safe(value)).append('\n');
	}

}

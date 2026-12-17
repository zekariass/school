package com.nemaz.school.subscriptions.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.subscriptions.PriceCurrencyPolicy;
import com.nemaz.school.subscriptions.SchoolPriceCalculator;
import com.nemaz.school.subscriptions.SchoolPriceCalculator.Mode;
import com.nemaz.school.subscriptions.SchoolPriceCalculator.Tier;
import com.nemaz.school.subscriptions.application.PlanPriceModels.CreatePlanPriceRequest;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PlanPriceList;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PlanPriceTier;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PlanPriceView;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PlanSummary;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PlanUpdateRequest;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PriceKind;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PriceState;
import com.nemaz.school.subscriptions.application.PlanPriceModels.PricingMode;
import com.nemaz.school.subscriptions.application.PlanPriceModels.RetirePlanPriceRequest;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The platform's price list, for platform administrators ({@code platform.billing.manage}). <b>Prices are data, never constants:</b>
 * a price is a row of {@code plan_prices} per plan and country (with its currency), versioned, and nothing is edited or deleted
 * (the table's trigger refuses it), so the history is the list itself and the audit says who added or retired each version.
 * <ul>
 * <li><b>Change</b> = a new STANDARD version with an effective-from date later than the country's latest standard price; it applies
 * to quotes from that instant on and to nothing issued before (an invoice copies the price it was issued at, and the database
 * refuses to edit an issued invoice).</li>
 * <li><b>Promotion</b> = a version with an end, in the standard price's currency, not above it, never overlapping another promotion.</li>
 * <li><b>Retire</b> = a date from which the version is not offered: for the standard price in force the country cannot be
 * subscribed any more (renewals included) until a newer standard price is added; an invoice already issued stays payable.</li>
 * <li>Every mutation locks the plan row (one change at a time), validates and is audited with ids, codes and amounts.</li>
 * </ul>
 */
@Service
@Transactional
public class PlanPriceService {

	/** Clock skew only: a price may start "now" even if the browser's clock is a few minutes behind. Not a business rule. */
	private static final Duration SKEW = Duration.ofMinutes(5);

	/** A price may be scheduled at most this far ahead (a typo guard), and a promotion may last at most this long. */
	private static final Duration MAX_AHEAD = Duration.ofDays(730);

	private static final Duration MAX_PROMOTION = Duration.ofDays(1095);

	/** An amount above this is a typo, not a price (also keeps the arithmetic far from overflow). */
	private static final long MAX_AMOUNT_MINOR = 1_000_000_000_000L;

	/** At most this many size bands or tiers per version (a screen of them, not a table). */
	private static final int MAX_TIERS = 20;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final Clock clock;

	private final ObjectProvider<PriceCurrencyPolicy> currencies;

	PlanPriceService(JdbcClient jdbc, AuditLog audit, Clock clock, ObjectProvider<PriceCurrencyPolicy> currencies) {
		this.currencies = currencies;
		this.jdbc = jdbc;
		this.audit = audit;
		this.clock = clock;
	}

	private record Plan(UUID id, String code, String audience, String period) {
	}

	// --- plans -------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<PlanSummary> plans() {
		String language = LocaleContextHolder.getLocale().getLanguage().toLowerCase(Locale.ROOT);
		return this.jdbc.sql("""
				select code, audience, coalesce(name_i18n ->> :lang, name_i18n ->> 'en', code) as name, billing_period, is_active
				  from subscription_plans order by audience, code""")
			.param("lang", language)
			.query((rs, i) -> new PlanSummary(rs.getString("code"), rs.getString("audience"), rs.getString("name"), rs.getString("billing_period"),
					rs.getBoolean("is_active")))
			.list();
	}

	/** Changes the billing period and whether the plan can be bought. A tutor plan is billed monthly, half-yearly or yearly (400 otherwise). */
	public PlanSummary updatePlan(CurrentUser user, String code, PlanUpdateRequest r) {
		Plan plan = lockPlan(code);
		String period = (r.billingPeriod() != null) ? r.billingPeriod() : plan.period();
		if ("TUTOR".equals(plan.audience()) && !("MONTHLY".equals(period) || "HALF_YEARLY".equals(period) || "YEARLY".equals(period))) {
			throw ApiException.badRequest("billing.period_not_supported");
		}
		if ("SCHOOL".equals(plan.audience()) && r.billingPeriod() != null && !"YEARLY".equals(r.billingPeriod())) {
			// M31: schools pay yearly (owner, 16 December 2026)
			throw ApiException.badRequest("billing.period_not_supported");
		}
		if (!"TUTOR".equals(plan.audience()) && r.billingPeriod() != null && plan.period() == null) {
			// a free plan has no period: giving it one would make it billable by accident
			throw ApiException.badRequest("billing.period_not_supported");
		}
		this.jdbc.sql("update subscription_plans set billing_period = :period, is_active = coalesce(:active, is_active) where id = :id")
			.param("period", period)
			.param("active", r.active())
			.param("id", plan.id())
			.update();
		this.audit.record(AuditEntry.of("billing.plan.update", AuditOutcome.SUCCESS)
			.target("subscription_plan", plan.id())
			.metadata("plan", plan.code())
			.metadata("billingPeriod", period)
			.metadata("previousBillingPeriod", plan.period())
			.metadata("active", r.active()));
		return plans().stream().filter((p) -> p.code().equals(plan.code())).findFirst().orElseThrow();
	}

	// --- prices ------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public PlanPriceList prices(String planCode, String countryCode) {
		Plan plan = plan(planCode, false);
		Instant now = now();
		List<Row> rows = rows(plan.id(), countryCode);
		java.util.Map<UUID, List<PlanPriceTier>> tiers = tiersOf(rows);
		return new PlanPriceList(plan.code(), rows.stream().map((r) -> view(plan.code(), r, rows, now, tiers.getOrDefault(r.id(), List.of()))).toList());
	}

	public PlanPriceView create(CurrentUser user, String planCode, CreatePlanPriceRequest r) {
		Plan plan = lockPlan(planCode);
		Instant now = now();
		PricingMode mode = (r.pricingMode() != null) ? r.pricingMode() : PricingMode.FLAT;
		boolean school = "SCHOOL".equals(plan.audience());
		if (mode != PricingMode.FLAT && (!school || r.kind() != PriceKind.STANDARD)) {
			// size pricing is for a school plan's standard price only
			throw ApiException.badRequest("billing.pricing_mode_not_supported");
		}
		if (school && r.kind() == PriceKind.PROMOTION) {
			// a school's quote never reads promotions (M31): one would be offered and never charged
			throw ApiException.conflict("billing.promotion_not_supported");
		}
		List<Tier> tiers = r.tiers().stream()
			.map((t) -> new Tier(t.minStudents(), t.maxStudents(), t.amountMinor(), (t.discountBasisPoints() != null) ? t.discountBasisPoints() : 0))
			.toList();
		if (SchoolPriceCalculator.validate(Mode.valueOf(mode.name()), tiers, MAX_TIERS, MAX_AMOUNT_MINOR) != null) {
			throw ApiException.badRequest("billing.tiers_invalid");
		}
		long amount;
		if (mode == PricingMode.BAND) {
			if (r.amountMinor() != null && r.amountMinor() != 0) {
				throw ApiException.badRequest("billing.amount_invalid");
			}
			amount = 0;
		}
		else {
			if (r.amountMinor() == null) {
				throw ApiException.badRequest("billing.amount_invalid");
			}
			amount = r.amountMinor();
		}
		long floor = ("TUTOR".equals(plan.audience()) || mode == PricingMode.PER_STUDENT) ? 1 : 0;
		if (amount < floor || amount > MAX_AMOUNT_MINOR) {
			throw ApiException.badRequest("billing.amount_invalid");
		}
		// what a school could be charged at most: the dearest band, or one student (what must be collectable)
		long chargeable = (mode == PricingMode.BAND) ? tiers.stream().mapToLong(Tier::amountMinor).max().orElse(0) : amount;
		if (!exists("select exists (select 1 from countries where code = :v)", r.countryCode())) {
			throw ApiException.badRequest("billing.country_invalid");
		}
		if (!exists("select exists (select 1 from currencies where code = :v)", r.currencyCode())) {
			throw ApiException.badRequest("billing.currency_invalid");
		}
		// a price nobody can pay would make a trial unconvertible: the country must have an enabled provider that collects the currency
		PriceCurrencyPolicy collectable = this.currencies.getIfAvailable();
		if (chargeable > 0 && collectable != null && !collectable.collectable(r.countryCode(), r.currencyCode())) {
			throw ApiException.unprocessable("billing.currency_not_collectable");
		}
		Instant from = (r.effectiveFrom() != null) ? micros(r.effectiveFrom()) : now;
		if (from.isBefore(now.minus(SKEW))) {
			throw ApiException.badRequest("billing.effective_in_past");
		}
		if (from.isAfter(now.plus(MAX_AHEAD))) {
			throw ApiException.badRequest("billing.effective_too_far");
		}
		Instant until = (r.effectiveUntil() != null) ? micros(r.effectiveUntil()) : null;
		Row standardAtStart = rows(plan.id(), r.countryCode()).stream()
			.filter((x) -> x.kind() == PriceKind.STANDARD && !x.from().isAfter(from) && java.util.Objects.equals(x.period(), plan.period()))
			.findFirst()
			.orElse(null);
		if (r.kind() == PriceKind.STANDARD) {
			if (until != null) {
				throw ApiException.badRequest("billing.window_invalid");
			}
			Instant latest = this.jdbc.sql("select max(effective_from) from plan_prices where plan_id = :plan and country_code = :c and kind = 'STANDARD'")
				.param("plan", plan.id())
				.param("c", r.countryCode())
				.query((rs, i) -> Rows.instant(rs, "max"))
				.optional()
				.orElse(null);
			if (latest != null && !from.isAfter(latest)) {
				throw ApiException.conflict("billing.price_not_newer");
			}
		}
		else {
			if (until == null || !until.isAfter(from) || until.isAfter(from.plus(MAX_PROMOTION))) {
				throw ApiException.badRequest("billing.window_invalid");
			}
			if (standardAtStart == null) {
				throw ApiException.conflict("billing.no_standard_price");
			}
			if (!standardAtStart.currency().equals(r.currencyCode())) {
				throw ApiException.conflict("billing.promotion_currency_mismatch");
			}
			if (amount > standardAtStart.amount()) {
				throw ApiException.badRequest("billing.promotion_not_lower");
			}
			boolean overlaps = this.jdbc.sql("""
					select exists (select 1 from plan_prices where plan_id = :plan and country_code = :c and kind = 'PROMOTION'
					                 and tstzrange(effective_from, least(effective_until, coalesce(retired_at, effective_until))) && tstzrange(:from, :until))""")
				.param("plan", plan.id())
				.param("c", r.countryCode())
				.param("from", Timestamp.from(from))
				.param("until", Timestamp.from(until))
				.query(Boolean.class)
				.single();
			if (overlaps) {
				throw ApiException.conflict("billing.promotion_overlaps");
			}
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into plan_prices (id, plan_id, country_code, currency_code, amount_minor, kind, effective_from, effective_until, created_by, billing_period,
				                         pricing_mode)
				values (:id, :plan, :c, :cur, :amount, :kind, :from, :until, :by, :period, :mode)""")
			.param("id", id)
			.param("plan", plan.id())
			.param("c", r.countryCode())
			.param("cur", r.currencyCode())
			.param("amount", amount)
			.param("kind", r.kind().name())
			.param("from", Timestamp.from(from))
			.param("until", (until != null) ? Timestamp.from(until) : null)
			.param("by", user.userId())
			.param("period", plan.period())
			.param("mode", mode.name())
			.update();
		for (Tier t : tiers) {
			this.jdbc.sql("insert into plan_price_tiers (price_id, min_students, max_students, amount_minor, discount_bp) values (:p, :min, :max, :amount, :bp)")
				.param("p", id)
				.param("min", t.minStudents())
				.param("max", t.maxStudents())
				.param("amount", t.amountMinor())
				.param("bp", t.discountBp())
				.update();
		}
		this.audit.record(AuditEntry.of("billing.price.create", AuditOutcome.SUCCESS)
			.target("plan_price", id)
			.metadata("plan", plan.code())
			.metadata("country", r.countryCode())
			.metadata("currency", r.currencyCode())
			.metadata("amountMinor", amount)
			.metadata("kind", r.kind().name())
			.metadata("pricingMode", mode.name())
			.metadata("tiers", tiers.size())
			.metadata("billingPeriod", plan.period())
			.metadata("effectiveFrom", from.toString())
			.metadata("effectiveUntil", (until != null) ? until.toString() : null));
		return one(plan, id, now);
	}

	public PlanPriceView retire(CurrentUser user, String planCode, UUID priceId, RetirePlanPriceRequest r) {
		Plan plan = lockPlan(planCode);
		Instant now = now();
		Row row = rows(plan.id(), null).stream().filter((x) -> x.id().equals(priceId)).findFirst()
			.orElseThrow(() -> ApiException.notFound("billing.price_not_found"));
		if (row.retiredAt() != null) {
			throw ApiException.conflict("billing.price_retired");
		}
		Instant at = (r != null && r.effectiveAt() != null) ? micros(r.effectiveAt()) : now;
		if (at.isBefore(now.minus(SKEW)) || at.isBefore(row.from())) {
			throw ApiException.badRequest("billing.effective_in_past");
		}
		if (at.isAfter(now.plus(MAX_AHEAD))) {
			throw ApiException.badRequest("billing.effective_too_far");
		}
		this.jdbc.sql("update plan_prices set retired_at = :at, retired_by = :by where id = :id")
			.param("at", Timestamp.from(at))
			.param("by", user.userId())
			.param("id", priceId)
			.update();
		this.audit.record(AuditEntry.of("billing.price.retire", AuditOutcome.SUCCESS)
			.target("plan_price", priceId)
			.metadata("plan", plan.code())
			.metadata("country", row.country())
			.metadata("kind", row.kind().name())
			.metadata("effectiveAt", at.toString()));
		return one(plan, priceId, now);
	}

	// --- helpers -----------------------------------------------------------------------------------

	/**
	 * The clock at the precision the database keeps (microseconds): a price that starts "now" is stored rounded, and with the
	 * nanoseconds of a Linux clock it would otherwise read as one instant in the future (SCHEDULED) right after it was created.
	 */
	private Instant now() {
		return micros(this.clock.instant());
	}

	private static Instant micros(Instant instant) {
		return instant.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
	}

	private record Row(UUID id, String country, String currency, long amount, PriceKind kind, Instant from, Instant until, Instant retiredAt,
			Instant createdAt, String period, PricingMode mode) {
	}

	private static Row row(ResultSet rs, int i) throws SQLException {
		return new Row(Rows.uuid(rs, "id"), rs.getString("country_code").trim(), rs.getString("currency_code").trim(), rs.getLong("amount_minor"),
				PriceKind.valueOf(rs.getString("kind")), Rows.instant(rs, "effective_from"), Rows.instant(rs, "effective_until"),
				Rows.instant(rs, "retired_at"), Rows.instant(rs, "created_at"), rs.getString("billing_period"), PricingMode.valueOf(rs.getString("pricing_mode")));
	}

	/** The tiers of the versions, by version id (ordered by their start). */
	private java.util.Map<UUID, List<PlanPriceTier>> tiersOf(List<Row> rows) {
		java.util.Map<UUID, List<PlanPriceTier>> byPrice = new java.util.HashMap<>();
		if (rows.isEmpty()) {
			return byPrice;
		}
		this.jdbc.sql("select price_id, min_students, max_students, amount_minor, discount_bp from plan_price_tiers where price_id in (:ids) order by price_id, min_students")
			.param("ids", rows.stream().map(Row::id).toList())
			.query((rs, n) -> {
				byPrice.computeIfAbsent(Rows.uuid(rs, "price_id"), (k) -> new java.util.ArrayList<>())
					.add(new PlanPriceTier(rs.getInt("min_students"), rs.getObject("max_students", Integer.class), rs.getObject("amount_minor", Long.class),
							rs.getInt("discount_bp")));
				return null;
			})
			.list();
		return byPrice;
	}

	/** The plan's price rows, newest standard first within a country (so the first started standard row is the one in force). */
	private List<Row> rows(UUID planId, String country) {
		return this.jdbc.sql("""
				select id, country_code, currency_code, amount_minor, kind, effective_from, effective_until, retired_at, created_at, billing_period, pricing_mode
				  from plan_prices where plan_id = :plan and (cast(:country as text) is null or country_code = :country)
				 order by country_code, kind desc, effective_from desc, id""")
			.param("plan", planId)
			.param("country", country)
			.query(PlanPriceService::row)
			.list();
	}

	private PlanPriceView one(Plan plan, UUID id, Instant now) {
		List<Row> rows = rows(plan.id(), null);
		Row row = rows.stream().filter((x) -> x.id().equals(id)).findFirst().orElseThrow();
		return view(plan.code(), row, rows, now, tiersOf(List.of(row)).getOrDefault(id, List.of()));
	}

	private static PlanPriceView view(String planCode, Row r, List<Row> all, Instant now, List<PlanPriceTier> tiers) {
		PriceState state;
		if (r.retiredAt() != null && !r.retiredAt().isAfter(now)) {
			state = PriceState.RETIRED;
		}
		else if (r.from().isAfter(now)) {
			state = PriceState.SCHEDULED;
		}
		else if (r.kind() == PriceKind.PROMOTION) {
			state = (r.until() != null && !r.until().isAfter(now)) ? PriceState.EXPIRED : PriceState.CURRENT;
		}
		else {
			boolean newer = all.stream()
				.anyMatch((x) -> x.kind() == PriceKind.STANDARD && x.country().equals(r.country()) && x.from().isAfter(r.from()) && !x.from().isAfter(now));
			state = newer ? PriceState.SUPERSEDED : PriceState.CURRENT;
		}
		return new PlanPriceView(r.id(), planCode, r.period(), r.country(), r.currency(), r.amount(), r.kind(), r.from(), r.until(), r.retiredAt(), state,
				r.createdAt(), r.mode(), tiers);
	}

	private Plan plan(String code, boolean lock) {
		return this.jdbc.sql("select id, code, audience, billing_period from subscription_plans where code = :code" + (lock ? " for update" : ""))
			.param("code", code)
			.query((rs, i) -> new Plan(Rows.uuid(rs, "id"), rs.getString("code"), rs.getString("audience"), rs.getString("billing_period")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("billing.plan_not_found"));
	}

	private Plan lockPlan(String code) {
		return plan(code, true);
	}

	private boolean exists(String sql, String value) {
		return this.jdbc.sql(sql).param("v", value).query(Boolean.class).single();
	}

}

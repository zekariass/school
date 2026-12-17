package com.nemaz.school.subscriptions.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.subscriptions.PlanPricing;
import com.nemaz.school.subscriptions.PriceQuote;
import com.nemaz.school.subscriptions.SchoolPriceCalculator;
import com.nemaz.school.subscriptions.SchoolPriceCalculator.Breakdown;
import com.nemaz.school.subscriptions.SchoolPriceCalculator.Mode;
import com.nemaz.school.subscriptions.SchoolPriceCalculator.Tier;
import com.nemaz.school.subscriptions.SchoolPriceQuote;
import com.nemaz.school.subscriptions.domain.BillingPeriod;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The price of a plan in a country at an instant ({@link PlanPricing}). Read live on every call, nothing is cached: a platform
 * administrator's new version, promotion or retirement applies to the very next quote and to nothing issued before.
 * <ul>
 * <li>The <b>standard price</b> is the newest version that has started ({@code effective_from <= at}); when that one was retired
 * ({@code retired_at <= at}) the country has no price (an older version never comes back: a retirement withdraws the plan from
 * sale there until a newer version is added).</li>
 * <li>A <b>promotion</b> in force ({@code effective_from <= at < effective_until}, not retired) in the standard price's currency
 * replaces it when it is lower.</li>
 * </ul>
 */
@Component
class DefaultPlanPricing implements PlanPricing {

	private final JdbcClient jdbc;

	DefaultPlanPricing(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	private record Plan(UUID id, String code, BillingPeriod period) {
	}

	private record Price(UUID id, String currency, long amount, Instant until, boolean retired, String period) {
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<PriceQuote> quote(String planCode, String countryCode, Instant at) {
		if (planCode == null || countryCode == null || at == null) {
			return Optional.empty();
		}
		Plan plan = this.jdbc.sql("select id, code, billing_period from subscription_plans where code = :code and is_active")
			.param("code", planCode)
			.query((rs, i) -> new Plan(Rows.uuid(rs, "id"), rs.getString("code"),
					(rs.getString("billing_period") == null) ? null : BillingPeriod.valueOf(rs.getString("billing_period"))))
			.optional()
			.orElse(null);
		if (plan == null || plan.period() == null) {
			return Optional.empty();
		}
		Timestamp when = Timestamp.from(at);
		Price standard = this.jdbc.sql("""
				select id, currency_code, amount_minor, retired_at, billing_period from plan_prices
				 where plan_id = :plan and country_code = :country and kind = 'STANDARD' and effective_from <= :at
				 order by effective_from desc limit 1""")
			.param("plan", plan.id())
			.param("country", countryCode)
			.param("at", when)
			.query((rs, i) -> {
				Instant retired = Rows.instant(rs, "retired_at");
				return new Price(Rows.uuid(rs, "id"), rs.getString("currency_code").trim(), rs.getLong("amount_minor"), null,
						retired != null && !retired.isAfter(at), rs.getString("billing_period"));
			})
			.optional()
			.orElse(null);
		// a price says what one period of ITS billing period buys: after the plan's period changed, the old prices are not quoted
		if (standard == null || standard.retired() || !plan.period().name().equals(standard.period())) {
			return Optional.empty();
		}
		Price promotion = this.jdbc.sql("""
				select id, currency_code, amount_minor, effective_until from plan_prices
				 where plan_id = :plan and country_code = :country and kind = 'PROMOTION' and currency_code = :currency and billing_period = :period
				   and effective_from <= :at and effective_until > :at and (retired_at is null or retired_at > :at)
				 order by amount_minor, effective_from desc limit 1""")
			.param("plan", plan.id())
			.param("country", countryCode)
			.param("currency", standard.currency())
			.param("period", plan.period().name())
			.param("at", when)
			.query((rs, i) -> new Price(Rows.uuid(rs, "id"), rs.getString("currency_code").trim(), rs.getLong("amount_minor"),
					Rows.instant(rs, "effective_until"), false, null))
			.optional()
			.orElse(null);
		boolean promoted = promotion != null && promotion.amount() < standard.amount();
		Price chosen = promoted ? promotion : standard;
		return Optional.of(new PriceQuote(plan.id(), plan.code(), chosen.id(), plan.period().name(), plan.period().months(), countryCode,
				chosen.currency(), chosen.amount(), standard.amount(), promoted, promoted ? promotion.until() : null));
	}


	private record SchoolPlan(UUID id, String code, BillingPeriod period, Long maxStudents) {
	}

	private record StandardPrice(UUID id, String currency, long amount, Mode mode) {
	}

	/**
	 * A school's yearly price (M31): the standard version in force for the plan and country (the same choice as {@link #quote}: the
	 * newest started version, nothing when that one was retired or is for another billing period), priced for the size by
	 * {@link SchoolPriceCalculator}. Promotions are not read for school plans. Read live, nothing is cached.
	 */
	@Override
	@Transactional(readOnly = true)
	public Optional<SchoolPriceQuote> quoteForSchool(String planCode, String countryCode, Instant at, int students, int schoolDiscountBp) {
		if (planCode == null || countryCode == null || at == null || students < 0) {
			return Optional.empty();
		}
		SchoolPlan plan = this.jdbc.sql("""
				select p.id, p.code, p.billing_period, e.limit_value, coalesce(e.enabled, false) as limited
				  from subscription_plans p
				  left join plan_entitlements e on e.plan_id = p.id and e.feature_key = 'max_students'
				 where p.code = :code and p.is_active and p.audience = 'SCHOOL'""")
			.param("code", planCode)
			.query((rs, i) -> new SchoolPlan(Rows.uuid(rs, "id"), rs.getString("code"),
					(rs.getString("billing_period") == null) ? null : BillingPeriod.valueOf(rs.getString("billing_period")),
					rs.getBoolean("limited") ? rs.getObject("limit_value", Long.class) : null))
			.optional()
			.orElse(null);
		if (plan == null || plan.period() == null) {
			return Optional.empty();
		}
		StandardPrice price = this.jdbc.sql("""
				select id, currency_code, amount_minor, retired_at, billing_period, pricing_mode from plan_prices
				 where plan_id = :plan and country_code = :country and kind = 'STANDARD' and effective_from <= :at
				 order by effective_from desc limit 1""")
			.param("plan", plan.id())
			.param("country", countryCode)
			.param("at", Timestamp.from(at))
			.query((rs, i) -> {
				Instant retired = Rows.instant(rs, "retired_at");
				boolean usable = (retired == null || retired.isAfter(at)) && plan.period().name().equals(rs.getString("billing_period"));
				return new StandardPrice(usable ? Rows.uuid(rs, "id") : null, rs.getString("currency_code").trim(), rs.getLong("amount_minor"),
						Mode.valueOf(rs.getString("pricing_mode")));
			})
			.optional()
			.filter((p) -> p.id() != null)
			.orElse(null);
		if (price == null) {
			return Optional.empty();
		}
		List<Tier> tiers = this.jdbc.sql("select min_students, max_students, amount_minor, discount_bp from plan_price_tiers where price_id = :price order by min_students")
			.param("price", price.id())
			.query((rs, i) -> new Tier(rs.getInt("min_students"), rs.getObject("max_students", Integer.class), rs.getObject("amount_minor", Long.class),
					rs.getInt("discount_bp")))
			.list();
		// a FLAT price of 0 is the placeholder of a plan nobody sells yet; a tiered version without valid tiers prices nobody
		boolean sellable = switch (price.mode()) {
			case FLAT -> price.amount() > 0;
			case PER_STUDENT -> price.amount() > 0;
			case BAND -> true;
		};
		if (!sellable || SchoolPriceCalculator.validate(price.mode(), tiers, Integer.MAX_VALUE, Long.MAX_VALUE) != null) {
			return Optional.empty();
		}
		Breakdown breakdown = SchoolPriceCalculator.calculate(price.mode(), price.amount(), tiers, students, schoolDiscountBp);
		PriceQuote quote = new PriceQuote(plan.id(), plan.code(), price.id(), plan.period().name(), plan.period().months(), countryCode,
				price.currency(), breakdown.amountMinor(), breakdown.listAmountMinor(), false, null);
		boolean fits = plan.maxStudents() == null || students <= plan.maxStudents();
		return Optional.of(new SchoolPriceQuote(quote, breakdown, plan.maxStudents(), fits));
	}

}

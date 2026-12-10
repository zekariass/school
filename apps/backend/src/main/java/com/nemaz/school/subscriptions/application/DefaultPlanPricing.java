package com.nemaz.school.subscriptions.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.subscriptions.PlanPricing;
import com.nemaz.school.subscriptions.PriceQuote;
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

}

package com.nemaz.school.moderation.application;

import java.time.Duration;
import java.util.Locale;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.moderation.application.ModerationModels.EmergencyInfoView;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The per-country emergency text of the reporting screens (docs/Safeguarding_Rules.md decision 10): configurable data, in the
 * caller's language (English when the language has no text). The text of a placeholder country is flagged
 * {@code reviewed: false} until the owner supplies the final wording and numbers. The country is always asked for explicitly
 * and a country without a row answers 404 {@code safety.emergency_info_not_found}: safety numbers of another country are never
 * served instead (they would send a child to the wrong helpline).
 * <p>
 * The read is <b>public</b> (a child on the sign-in screen must see it) and never looks at who calls: only the client address is
 * used, to limit it ({@code safeguarding.emergency_info.per_minute}, answering 429 {@code safety.emergency_info_rate_limited}).
 */
@Service
public class EmergencyInfoService {

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final RateLimiter limiter;

	private final ModerationSettings settings;

	EmergencyInfoService(JdbcClient jdbc, JsonMapper json, RateLimiter limiter, ModerationSettings settings) {
		this.jdbc = jdbc;
		this.json = json;
		this.limiter = limiter;
		this.settings = settings;
	}

	@Transactional(readOnly = true)
	public EmergencyInfoView forCountry(String country) {
		String address = ClientRequests.ip();
		this.limiter.consume("safety-emergency-info", (address != null) ? address : "unknown", this.settings.emergencyInfoPerMinute(),
				Duration.ofMinutes(1), "safety.emergency_info_rate_limited", RateLimiter.FailureMode.OPEN);
		if (country == null || country.length() != 2) {
			throw ApiException.badRequest("safety.country_invalid");
		}
		String code = country.toUpperCase(Locale.ROOT);
		record Row(String text, boolean reviewed) {
		}
		Row row = this.jdbc.sql("select text_i18n::text as text, reviewed from emergency_information where country_code = :c")
			.param("c", code)
			.query((rs, i) -> new Row(rs.getString("text"), rs.getBoolean("reviewed")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("safety.emergency_info_not_found"));
		JsonNode texts = this.json.readTree(row.text());
		String language = LocaleContextHolder.getLocale().getLanguage();
		JsonNode chosen = texts.has(language) ? texts.get(language) : texts.get("en");
		return new EmergencyInfoView(code, (chosen != null) ? chosen.asString() : "", row.reviewed());
	}

}

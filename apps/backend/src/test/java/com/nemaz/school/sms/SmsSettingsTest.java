package com.nemaz.school.sms;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.sms.application.SmsLimitKeys;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The floors: every SMS number has a safe bound that nobody can set a weaker value past (the definition's schema and the guard
 * both enforce it), the cross rules hold, and the bounds in code are the bounds in the database.
 */
@IntegrationTest
class SmsSettingsTest {

	@Autowired
	SettingsService settings;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	JsonMapper json;

	@AfterEach
	void clean() {
		this.jdbc.update("delete from settings where key like 'sms.%'");
	}

	private ApiException refused(String key, SettingScope scope, Object value) {
		return org.junit.jupiter.api.Assertions.assertThrows(ApiException.class,
				() -> this.settings.set(key, scope, this.json.valueToTree(value), null));
	}

	@Test
	void everyLimitRefusesAValueWeakerThanItsBoundAndAcceptsTheBound() {
		for (SmsLimitKeys key : SmsLimitKeys.values()) {
			SettingScope scope = key.perCountry() ? SettingScope.country(countryCode()) : SettingScope.platform();
			refused(key.key(), scope, key.max() + 1);
			refused(key.key(), scope, key.min() - 1);
			refused(key.key(), scope, "5");
			assertThat(this.settings.getInt(key.key(), scope)).contains(key.defaultValue());
			if (key != SmsLimitKeys.BUDGET_HOURLY && key != SmsLimitKeys.BUDGET_DAILY) {
				this.settings.set(key.key(), scope, this.json.valueToTree(key.max()), null);
				this.settings.set(key.key(), scope, this.json.valueToTree(key.min()), null);
			}
		}
	}

	private String countryCode() {
		return this.jdbc.queryForObject("select code from countries where status = 'ENABLED' order by code limit 1", String.class);
	}

	@Test
	void theSpecificNumbersTheOwnerAskedFor() {
		// per-phone, per-address, per-prefix, per-country, budgets and cooldown all have a ceiling (or, for a cooldown, a floor)
		assertThat(SmsLimitKeys.CODES_PER_PHONE_PER_HOUR.max()).isLessThanOrEqualTo(10);
		assertThat(SmsLimitKeys.RESEND_COOLDOWN_SECONDS.min()).isGreaterThanOrEqualTo(20);
		refused("sms.signin.resend_cooldown_seconds", SettingScope.platform(), 0);
		refused("sms.signin.per_address_per_hour", SettingScope.platform(), 100_000);
		refused("sms.budget.hourly", SettingScope.platform(), 1_000_000);
	}

	@Test
	void aLimitThatIsNotPerCountryCannotBeOverriddenForACountry() {
		refused("sms.signin.codes_per_phone_per_hour", SettingScope.country(countryCode()), 3);
	}

	@Test
	void theDailyBudgetNeverFallsBelowTheHourlyOne() {
		this.settings.set("sms.budget.daily", SettingScope.platform(), this.json.valueToTree(1000), null);
		this.settings.set("sms.budget.hourly", SettingScope.platform(), this.json.valueToTree(900), null);
		assertThat(refused("sms.budget.hourly", SettingScope.platform(), 1100).code()).isEqualTo("sms.budget_inconsistent");
		assertThat(refused("sms.budget.daily", SettingScope.platform(), 800).code()).isEqualTo("sms.budget_inconsistent");
		// a country's own hourly budget is held against the daily budget that applies to it
		assertThat(refused("sms.budget.hourly", SettingScope.country(countryCode()), 1500).code()).isEqualTo("sms.budget_inconsistent");
	}

	@Test
	void theDenyListKeepsItsBaselineAndMayGrow() {
		List<String> grown = new ArrayList<>(SmsLimitKeys.BASELINE_DENY_PREFIXES);
		grown.add("+25399");
		this.settings.set(SmsLimitKeys.DENY_PREFIXES, SettingScope.platform(), this.json.valueToTree(grown), null);
		assertThat(this.settings.getStringList(SmsLimitKeys.DENY_PREFIXES, SettingScope.platform())).contains("+25399", "+979");
		List<String> shrunk = new ArrayList<>(SmsLimitKeys.BASELINE_DENY_PREFIXES);
		shrunk.remove("+979");
		assertThat(refused(SmsLimitKeys.DENY_PREFIXES, SettingScope.platform(), shrunk).code()).isEqualTo("sms.deny_prefixes_baseline");
		assertThat(refused(SmsLimitKeys.DENY_PREFIXES, SettingScope.platform(), List.of()).code()).isEqualTo("sms.deny_prefixes_baseline");
		// a prefix that is not "+digits" is refused by the schema
		refused(SmsLimitKeys.DENY_PREFIXES, SettingScope.platform(), List.of("0979"));
	}

	@Test
	void theBoundsInCodeAreTheBoundsOfTheDefinitions() {
		for (SmsLimitKeys key : SmsLimitKeys.values()) {
			Map<String, Object> row = this.jdbc.queryForMap(
					"select value_schema::text as schema, default_value::text as def, allowed_scopes from setting_definitions where key = ?",
					key.key());
			JsonNode schema = this.json.readTree((String) row.get("schema"));
			assertThat(schema.path("minimum").asInt()).as(key.key()).isEqualTo(key.min());
			assertThat(schema.path("maximum").asInt()).as(key.key()).isEqualTo(key.max());
			assertThat(Integer.parseInt((String) row.get("def"))).as(key.key()).isEqualTo(key.defaultValue());
			assertThat(String.valueOf(row.get("allowed_scopes")).contains("COUNTRY")).as(key.key()).isEqualTo(key.perCountry());
		}
		JsonNode deny = this.json.readTree(this.jdbc.queryForObject(
				"select default_value::text from setting_definitions where key = ?", String.class, SmsLimitKeys.DENY_PREFIXES));
		List<String> defaults = new ArrayList<>();
		deny.forEach((n) -> defaults.add(n.asString()));
		assertThat(defaults).containsExactlyElementsOf(SmsLimitKeys.BASELINE_DENY_PREFIXES);
	}

	/** The two keys the sign-in request path reads (identity must not depend on this module): same keys, same bounds, same defaults. */
	@Test
	void theSignInRequestPathReadsTheSameKeysAndBounds() {
		assertThat(SmsLimitKeys.PER_ADDRESS_PER_HOUR.key()).isEqualTo("sms.signin.per_address_per_hour");
		assertThat(SmsLimitKeys.PER_ADDRESS_PER_HOUR.defaultValue()).isEqualTo(12);
		assertThat(SmsLimitKeys.PER_ADDRESS_PER_HOUR.min()).isEqualTo(1);
		assertThat(SmsLimitKeys.PER_ADDRESS_PER_HOUR.max()).isEqualTo(30);
		assertThat(SmsLimitKeys.RESEND_COOLDOWN_SECONDS.key()).isEqualTo("sms.signin.resend_cooldown_seconds");
		assertThat(SmsLimitKeys.RESEND_COOLDOWN_SECONDS.defaultValue()).isEqualTo(30);
		assertThat(SmsLimitKeys.RESEND_COOLDOWN_SECONDS.min()).isEqualTo(20);
		assertThat(SmsLimitKeys.RESEND_COOLDOWN_SECONDS.max()).isEqualTo(600);
	}

	@Test
	void aStoredValueBelowTheBoundIsPulledBackWhenRead() {
		// a row written by hand (bypassing the settings service) never makes sending weaker than the bound allows
		this.jdbc.update("insert into settings (key, scope_type, value) values ('sms.signin.codes_per_phone_per_hour', 'PLATFORM', '99'::jsonb)");
		try {
			com.nemaz.school.sms.application.SmsSettings smsSettings = this.context.getBean(com.nemaz.school.sms.application.SmsSettings.class);
			assertThat(smsSettings.limit(SmsLimitKeys.CODES_PER_PHONE_PER_HOUR, null)).isEqualTo(10);
		}
		finally {
			this.jdbc.update("delete from settings where key = 'sms.signin.codes_per_phone_per_hour'");
		}
	}

	@Autowired
	org.springframework.context.ApplicationContext context;

}

package com.nemaz.school.tutors;

import java.util.List;
import java.util.Map;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas.Name;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M44, the marketplace settings: every switch ships off, every number has its seeded value, a floor and a ceiling; the exchange rate
 * of each currency is data with no default; and a money setting (commission, payout amounts, classroom cost) changes only with
 * {@code platform.tutoring.finance}, through whatever endpoint carries the change.
 */
@IntegrationTest
class TutoringSettingsTest extends TutorServicesTestSupport {

	private static final String SETTINGS = "/api/v1/platform/settings";

	private JsonNode definition(String key) {
		return this.json.readTree(this.jdbc.queryForObject("select json_build_object('value_schema', value_schema, 'default', default_value, 'scopes', allowed_scopes, 'module', module)::text "
				+ "from setting_definitions where key = ?", String.class, key));
	}

	private Map<String, Object> put(String key, Object scope, Object value) {
		return map("key", key, "scope", scope, "value", value);
	}

	private Object country() {
		return map("type", "COUNTRY", "countryCode", COUNTRY);
	}

	private Object platform() {
		return map("type", "PLATFORM");
	}

	@Test
	void everySwitchShipsOffAndEveryNumberHasItsSeededValue() {
		for (String off : List.of("tutoring.enabled", "tutoring.payments_enabled", "tutoring.home_enabled", "tutoring.group_classes_enabled", "tutoring.reviews_enabled")) {
			assertThat(definition(off).get("default").asBoolean()).as(off).isFalse();
		}
		assertThat(this.settings.getBoolean("tutoring.commission_enabled", SettingScope.platform())).isTrue();
		assertThat(this.settings.getInt("tutoring.commission_bps", SettingScope.platform())).contains(1500);
		assertThat(this.settings.getInt("tutoring.hold_minutes", SettingScope.platform())).contains(15);
		assertThat(this.settings.getInt("tutoring.cancel_free_hours", SettingScope.platform())).contains(24);
		assertThat(this.settings.getInt("tutoring.earnings_hold_days", SettingScope.platform())).contains(3);
		assertThat(this.settings.getInt("tutoring.payout_min_minor", SettingScope.platform())).isPresent();
		assertThat(this.settings.getInt("tutoring.payout_second_approval_minor", SettingScope.platform())).isPresent();
		assertThat(this.settings.getInt("tutoring.home_address_retention_days", SettingScope.platform())).contains(30);
		assertThat(this.settings.getObject("tutoring.durations", SettingScope.platform(), int[].class)).get().isEqualTo(new int[] { 30, 45, 60, 90 });
		assertThat(this.settings.getString("tutor_listing.mode", SettingScope.platform())).contains("PAID");
		// M50: the review window and the two minimums that keep one family from being picked out
		assertThat(this.settings.getInt("tutoring.review_window_days", SettingScope.platform())).contains(30);
		assertThat(this.settings.getInt("tutoring.reviews_min_count", SettingScope.platform())).contains(3);
		assertThat(this.settings.getInt("tutoring.recently_booked_min", SettingScope.platform())).contains(5);
		// the classroom cost: 0.002 and 0.0005 per participant-minute, 10,000 free minutes of each, a safety factor of 1.5, in US dollars
		assertThat(this.settings.getInt("classroom.cost.video_per_minute_micro_usd", SettingScope.platform())).contains(2000);
		assertThat(this.settings.getInt("classroom.cost.audio_per_minute_micro_usd", SettingScope.platform())).contains(500);
		assertThat(this.settings.getInt("classroom.cost.included_minutes_video", SettingScope.platform())).contains(10_000);
		assertThat(this.settings.getInt("classroom.cost.included_minutes_audio", SettingScope.platform())).contains(10_000);
		assertThat(this.settings.getInt("classroom.cost.safety_factor_pct", SettingScope.platform())).contains(150);
		assertThat(this.settings.getString("classroom.cost.currency", SettingScope.platform())).contains("USD");
	}

	@Test
	void everyCurrencyHasAnExchangeRateSettingWithNoDefaultAndOnlyAtPlatformLevel() throws Exception {
		List<String> currencies = this.jdbc.queryForList("select code from currencies", String.class).stream().map(String::trim).toList();
		assertThat(currencies).isNotEmpty();
		for (String currency : currencies) {
			JsonNode definition = definition("classroom.cost.fx." + currency);
			assertThat(definition.get("default").isNull()).as(currency).isTrue();
			assertThat(definition.get("scopes").valueStream().map(JsonNode::asString).toList()).containsExactly("PLATFORM");
			assertThat(this.settings.getObject("classroom.cost.fx." + currency, SettingScope.platform(), java.math.BigDecimal.class)).as(currency).isEmpty();
		}
		// a rate is a positive number; zero, a negative one and a word are refused
		Persona admin = this.personas.platformAdmin();
		for (Object bad : List.of(0, -3, "130", 0.0000001)) {
			call(HttpMethod.PUT, SETTINGS, admin, put("classroom.cost.fx.ETB", platform(), bad), 400);
		}
		call(HttpMethod.PUT, SETTINGS, admin, put("classroom.cost.fx.ETB", platform(), 130.5), 200);
		assertThat(this.settings.getObject("classroom.cost.fx.ETB", SettingScope.platform(), java.math.BigDecimal.class)).get().isEqualTo(new java.math.BigDecimal("130.5"));
		// not at country level
		call(HttpMethod.PUT, SETTINGS, admin, put("classroom.cost.fx.ETB", country(), 130.5), 400);
	}

	@Test
	void numbersHaveFloorsAndCeilingsAndSwitchesAreBooleans() throws Exception {
		Persona admin = this.personas.platformAdmin();
		for (Object[] bad : new Object[][] { { "tutoring.commission_bps", 5001 }, { "tutoring.commission_bps", -1 }, { "tutoring.hold_minutes", 4 },
				{ "tutoring.hold_minutes", 61 }, { "tutoring.earnings_hold_days", 0 }, { "tutoring.cancel_free_hours", 169 }, { "tutoring.enabled", "yes" },
				{ "tutoring.durations", List.of() }, { "tutoring.durations", List.of(4) }, { "tutoring.durations", List.of(30, 1000) },
				{ "tutoring.durations", List.of(5, 10, 15, 20, 25, 30, 35, 40, 45) }, { "classroom.cost.safety_factor_pct", 99 },
				{ "classroom.cost.video_per_minute_micro_usd", 1_000_001 }, { "classroom.cost.currency", "usd" }, { "tutoring.home_address_retention_days", 0 },
				{ "tutor_listing.mode", "free" } }) {
			call(HttpMethod.PUT, SETTINGS, admin, put((String) bad[0], platform(), bad[1]), 400);
		}
		call(HttpMethod.PUT, SETTINGS, admin, put("tutoring.commission_bps", platform(), 2000), 200);
		assertThat(this.settings.getInt("tutoring.commission_bps", SettingScope.platform())).contains(2000);
		call(HttpMethod.PUT, SETTINGS, admin, put("tutoring.durations", platform(), List.of(20, 40)), 200);
		// a few settings are only for the platform (the hold is the platform's rule, not a country's)
		call(HttpMethod.PUT, SETTINGS, admin, put("tutoring.hold_minutes", country(), 20), 400);
		call(HttpMethod.PUT, SETTINGS, admin, put("classroom.cost.safety_factor_pct", country(), 200), 400);
	}

	@Test
	void aMoneySettingChangesOnlyWithTheFinancePermissionWhateverTheEndpoint() throws Exception {
		Persona countryAdmin = this.personas.get(Name.COUNTRY_ADMIN_ET);
		Persona settingsOnly = this.personas.withPlatformPermissions(Permissions.PLATFORM_SETTINGS_MANAGE);
		Persona finance = this.personas.withPlatformPermissions(Permissions.PLATFORM_SETTINGS_MANAGE, Permissions.PLATFORM_TUTORING_FINANCE);
		Persona admin = this.personas.platformAdmin();
		// the commission, a payout amount and a classroom cost rate: refused with a code to anyone without the permission
		for (Object[] money : new Object[][] { { "tutoring.commission_bps", 1800 }, { "tutoring.commission_enabled", false }, { "tutoring.payout_min_minor", 5000 },
				{ "tutoring.payout_second_approval_minor", 1_000_000 } }) {
			assertThat(code(call(HttpMethod.PUT, SETTINGS, countryAdmin, put((String) money[0], country(), money[1]), 403))).as((String) money[0]).isEqualTo("tutoring.finance_required");
			assertThat(code(call(HttpMethod.PUT, SETTINGS, settingsOnly, put((String) money[0], platform(), money[1]), 403))).isEqualTo("tutoring.finance_required");
		}
		assertThat(code(call(HttpMethod.PUT, SETTINGS, settingsOnly, put("classroom.cost.video_per_minute_micro_usd", platform(), 3000), 403))).isEqualTo("tutoring.finance_required");
		assertThat(code(call(HttpMethod.PUT, SETTINGS, settingsOnly, put("classroom.cost.fx.ETB", platform(), 100), 403))).isEqualTo("tutoring.finance_required");
		assertThat(this.settings.getInt("tutoring.commission_bps", SettingScope.platform())).contains(1500);
		// nor can they take an override away
		call(HttpMethod.PUT, SETTINGS, admin, put("tutoring.commission_bps", country(), 1700), 200);
		call(HttpMethod.DELETE, SETTINGS + "?key=tutoring.commission_bps&scopeType=COUNTRY&countryCode=" + COUNTRY, countryAdmin, null, 403);
		assertThat(this.settings.getInt("tutoring.commission_bps", SettingScope.country(COUNTRY))).contains(1700);
		// the finance permission, held by a platform administrator, does it (and it is audited by the settings service)
		call(HttpMethod.PUT, SETTINGS, finance, put("tutoring.commission_bps", country(), 1600), 200);
		assertThat(this.settings.getInt("tutoring.commission_bps", SettingScope.country(COUNTRY))).contains(1600);
		call(HttpMethod.DELETE, SETTINGS + "?key=tutoring.commission_bps&scopeType=COUNTRY&countryCode=" + COUNTRY, admin, null, 204);
		call(HttpMethod.PUT, SETTINGS, admin, put("classroom.cost.fx.ETB", platform(), 100), 200);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action like 'setting.%' and metadata::text like '%tutoring.commission_bps%'", Integer.class))
			.isGreaterThanOrEqualTo(2);
		// more money: the payments switch, the listing mode, the cancel window and the lengths
		for (Object[] money : new Object[][] { { "tutoring.payments_enabled", true }, { "tutor_listing.mode", "FREE" }, { "tutoring.cancel_free_hours", 12 },
				{ "tutoring.durations", List.of(30, 60) } }) {
			assertThat(code(call(HttpMethod.PUT, SETTINGS, countryAdmin, put((String) money[0], country(), money[1]), 403))).as((String) money[0]).isEqualTo("tutoring.finance_required");
			assertThat(code(call(HttpMethod.PUT, SETTINGS, settingsOnly, put((String) money[0], platform(), money[1]), 403))).isEqualTo("tutoring.finance_required");
			call(HttpMethod.PUT, SETTINGS, finance, put((String) money[0], platform(), money[1]), 200);
		}
		// the switches need platform.tutoring.manage at platform scope: a country administrator may not open the marketplace, nor finance alone
		Persona manage = this.personas.withPlatformPermissions(Permissions.PLATFORM_SETTINGS_MANAGE, Permissions.PLATFORM_TUTORING_MANAGE);
		for (String key : List.of("tutoring.enabled", "tutoring.home_enabled", "tutoring.group_classes_enabled", "tutoring.reviews_enabled")) {
			assertThat(code(call(HttpMethod.PUT, SETTINGS, countryAdmin, put(key, country(), true), 403))).as(key).isEqualTo("tutoring.manage_required");
			assertThat(code(call(HttpMethod.PUT, SETTINGS, settingsOnly, put(key, platform(), true), 403))).isEqualTo("tutoring.manage_required");
			assertThat(code(call(HttpMethod.PUT, SETTINGS, finance, put(key, platform(), true), 403))).isEqualTo("tutoring.manage_required");
			call(HttpMethod.PUT, SETTINGS, manage, put(key, platform(), true), 200);
			call(HttpMethod.PUT, SETTINGS, manage, put(key, country(), false), 200);
			call(HttpMethod.DELETE, SETTINGS + "?key=" + key + "&scopeType=COUNTRY&countryCode=" + COUNTRY, manage, null, 204);
			assertThat(code(call(HttpMethod.DELETE, SETTINGS + "?key=" + key + "&scopeType=PLATFORM", countryAdmin, null, 403))).isNotEmpty();
		}
		// the manage permission does not open the money
		assertThat(code(call(HttpMethod.PUT, SETTINGS, manage, put("tutoring.commission_bps", platform(), 1000), 403))).isEqualTo("tutoring.finance_required");
		// a setting that is neither money nor a switch stays with whoever manages settings
		call(HttpMethod.PUT, SETTINGS, settingsOnly, put("tutoring.review_window_days", platform(), 45), 200);
		assertThat(this.settings.getInt("tutoring.review_window_days", SettingScope.platform())).contains(45);
		this.settings.clear("tutoring.review_window_days", SettingScope.platform(), admin.userId());
		// a change made outside a request (a job, a fixture) is not asked
		this.settings.set("tutoring.commission_bps", SettingScope.platform(), this.json.valueToTree(1500), admin.userId());
		// nobody gets the permission by being a moderator or a school administrator
		assertThat(this.jdbc.queryForObject("""
				select count(*) from role_permissions rp join roles r on r.code = rp.role_code
				 where rp.permission_code in ('platform.tutoring.finance', 'platform.tutoring.manage') and r.is_system and rp.role_code <> 'PLATFORM_ADMIN'""", Integer.class))
			.isZero();
		assertThat(this.jdbc.queryForObject("""
				select count(*) from role_permissions rp join roles r on r.code = rp.role_code
				 where rp.permission_code in ('platform.tutoring.finance', 'platform.tutoring.manage') and r.is_system and rp.role_code = 'PLATFORM_ADMIN'""", Integer.class))
			.isEqualTo(2);
	}

}

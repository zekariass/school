package com.nemaz.school.sms.application;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.sms.domain.CountrySmsConfig;
import com.nemaz.school.sms.domain.SmsProviderConfig;
import com.nemaz.school.sms.domain.SmsProviderConfig.Kind;
import com.nemaz.school.sms.domain.SmsProviderConfig.WebhookMode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The two configuration tables, {@code sms_providers} and {@code sms_country_config} (plain reads and writes; rules live in the services). */
@Component
class SmsConfigStore {

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final Clock clock;

	SmsConfigStore(JdbcClient jdbc, JsonMapper json, Clock clock) {
		this.jdbc = jdbc;
		this.json = json;
		this.clock = clock;
	}

	List<SmsProviderConfig> providers() {
		return this.jdbc.sql(PROVIDER_SELECT + " order by id").query(this::providerRow).list();
	}

	Optional<SmsProviderConfig> provider(String id) {
		return this.jdbc.sql(PROVIDER_SELECT + " where id = :id").param("id", id).query(this::providerRow).optional();
	}

	private static final String PROVIDER_SELECT = """
			select id, kind, display_name, enabled, config::text as config, webhook_mode, webhook_header, webhook_secret_ref, updated_at
			from sms_providers""";

	private SmsProviderConfig providerRow(java.sql.ResultSet rs, int i) throws SQLException {
		return new SmsProviderConfig(rs.getString("id"), Kind.valueOf(rs.getString("kind")), rs.getString("display_name"),
				rs.getBoolean("enabled"), this.json.readTree(rs.getString("config")),
				WebhookMode.valueOf(rs.getString("webhook_mode")), rs.getString("webhook_header"),
				rs.getString("webhook_secret_ref"), rs.getTimestamp("updated_at").toInstant());
	}

	void saveProvider(SmsProviderConfig p, UUID actor) {
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				insert into sms_providers (id, kind, display_name, enabled, config, webhook_mode, webhook_header, webhook_secret_ref,
				                           created_at, updated_at, updated_by)
				values (:id, :kind, :name, :enabled, cast(:config as jsonb), :mode, :header, :secret, :now, :now, :actor)
				on conflict (id) do update set kind = excluded.kind, display_name = excluded.display_name, enabled = excluded.enabled,
				  config = excluded.config, webhook_mode = excluded.webhook_mode, webhook_header = excluded.webhook_header,
				  webhook_secret_ref = excluded.webhook_secret_ref, updated_at = excluded.updated_at, updated_by = excluded.updated_by""")
			.param("id", p.id())
			.param("kind", p.kind().name())
			.param("name", p.displayName())
			.param("enabled", p.enabled())
			.param("config", this.json.writeValueAsString(p.config()))
			.param("mode", p.webhookMode().name())
			.param("header", p.webhookHeader())
			.param("secret", p.webhookSecretRef())
			.param("now", now)
			.param("actor", actor)
			.update();
	}

	List<CountrySmsConfig> countries() {
		return this.jdbc.sql(COUNTRY_SELECT + " order by country_code").query(SmsConfigStore::countryRow).list();
	}

	Optional<CountrySmsConfig> country(String code) {
		return this.jdbc.sql(COUNTRY_SELECT + " where country_code = :code")
			.param("code", code)
			.query(SmsConfigStore::countryRow)
			.optional();
	}

	private static final String COUNTRY_SELECT = "select country_code, signin_enabled, provider_ids, sender_id from sms_country_config";

	private static CountrySmsConfig countryRow(java.sql.ResultSet rs, int i) throws SQLException {
		Array ids = rs.getArray("provider_ids");
		List<String> list = (ids != null) ? Arrays.asList((String[]) ids.getArray()) : List.of();
		return new CountrySmsConfig(rs.getString("country_code"), rs.getBoolean("signin_enabled"), list, rs.getString("sender_id"));
	}

	void saveCountry(CountrySmsConfig c, UUID actor) {
		this.jdbc.sql("""
				insert into sms_country_config (country_code, signin_enabled, provider_ids, sender_id, updated_at, updated_by)
				values (:code, :enabled, string_to_array(:ids, ','), :sender, :now, :actor)
				on conflict (country_code) do update set signin_enabled = excluded.signin_enabled,
				  provider_ids = excluded.provider_ids, sender_id = excluded.sender_id, updated_at = excluded.updated_at,
				  updated_by = excluded.updated_by""")
			.param("code", c.countryCode())
			.param("enabled", c.signinEnabled())
			.param("ids", String.join(",", c.providerIds()))
			.param("sender", c.senderId())
			.param("now", Timestamp.from(this.clock.instant()))
			.param("actor", actor)
			.update();
	}

}

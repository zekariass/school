package com.nemaz.school.sms.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.reference.CountryInfo;
import com.nemaz.school.reference.ReferenceData;
import com.nemaz.school.sms.domain.CountrySmsConfig;
import com.nemaz.school.sms.domain.SmsProviderConfig;
import com.nemaz.school.sms.domain.SmsProviderConfig.Kind;
import com.nemaz.school.sms.domain.SmsProviderConfig.WebhookMode;
import com.nemaz.school.sms.infrastructure.GatewaySmsAdapter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

/**
 * What a platform administrator does with SMS delivery: providers, per-country routing and limits, the delivery summary and the
 * alerts. Every change is audited with ids, codes and the names of the fields changed, never a configuration value, a credential
 * name's value or a number. A credential is the NAME of an environment variable ({@code SCHOOL_SMS_SECRET_...}); the answers show
 * which names are not set in this environment, never a value.
 */
@Service
public class SmsAdminService {

	private static final Pattern PROVIDER_ID = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");

	private static final Pattern SENDER_ID = Pattern.compile("^([A-Za-z0-9]{3,11}|\\+?[0-9]{3,15})$");

	private static final Pattern HEADER = Pattern.compile("^[A-Za-z][A-Za-z0-9-]{1,63}$");

	private static final int MAX_PROVIDERS_PER_COUNTRY = 5;

	@Schema(name = "SmsProviderView")
	public record ProviderView(@NotNull String id, @NotNull Kind kind, @NotNull String displayName, @NotNull boolean enabled,
			@NotNull JsonNode config, @NotNull WebhookMode webhookMode, String webhookHeader, String webhookSecretRef,
			@NotNull @Schema(description = "Names of the credentials the provider needs that are not set in this environment") List<String> missingSecrets,
			@NotNull @Schema(description = "Problems with the configuration (stable codes)") List<String> problems,
			@NotNull @Schema(description = "Enabled, valid and every credential set") boolean ready, @NotNull Instant updatedAt) {
	}

	@Schema(name = "SmsLimitView")
	public record LimitView(@NotNull String key, @NotNull int value, @NotNull int min, @NotNull int max,
			@NotNull int defaultValue, @NotNull boolean perCountry) {
	}

	@Schema(name = "SmsCountryView")
	public record CountryView(@NotNull String countryCode, @NotNull String name, @NotNull boolean countryEnabled,
			@NotNull boolean signinEnabled, @NotNull List<String> providerIds, String senderId,
			@NotNull @Schema(description = "Sign-in enabled and every provider ready") boolean ready,
			@NotNull List<String> problems, @NotNull List<LimitView> limits) {
	}

	@Schema(name = "SmsOverview")
	public record Overview(@NotNull List<ProviderView> providers, @NotNull List<CountryView> countries,
			@NotNull List<LimitView> limits, @NotNull List<String> denyPrefixes, @NotNull List<String> baselineDenyPrefixes) {
	}

	@Schema(name = "SmsAlertView")
	public record AlertView(@NotNull UUID id, @NotNull String kind, String countryCode, String providerId, Instant windowStart,
			@NotNull Instant firstSeenAt, @NotNull Instant lastSeenAt, @NotNull int occurrences, Instant acknowledgedAt) {
	}

	@Schema(name = "SmsSummary")
	public record Summary(@NotNull Instant since, @NotNull int hours, @NotNull List<DeliveryLedger.StatusCount> counts,
			@NotNull List<DeliveryLedger.ErrorCount> errors, @NotNull List<AlertView> openAlerts) {
	}

	private final SmsConfigStore store;

	private final ProviderRegistry providers;

	private final DeliveryLedger ledger;

	private final SmsAlerts alerts;

	private final SmsSettings smsSettings;

	private final SettingsService settings;

	private final ReferenceData reference;

	private final AuditLog audit;

	private final JsonMapper json;

	private final Clock clock;

	private final CountryResolver countries;

	SmsAdminService(SmsConfigStore store, ProviderRegistry providers, DeliveryLedger ledger, SmsAlerts alerts,
			SmsSettings smsSettings, SettingsService settings, ReferenceData reference, AuditLog audit, JsonMapper json,
			Clock clock, CountryResolver countries) {
		this.countries = countries;
		this.store = store;
		this.providers = providers;
		this.ledger = ledger;
		this.alerts = alerts;
		this.smsSettings = smsSettings;
		this.settings = settings;
		this.reference = reference;
		this.audit = audit;
		this.json = json;
		this.clock = clock;
	}

	// ------------------------------------------------------------------ reads

	@Transactional(readOnly = true)
	public Overview overview(String languageCode) {
		List<ProviderView> providerViews = this.store.providers().stream().map(this::view).toList();
		Map<String, ProviderView> byId = new LinkedHashMap<>();
		providerViews.forEach((p) -> byId.put(p.id(), p));
		Map<String, CountrySmsConfig> configured = new LinkedHashMap<>();
		this.store.countries().forEach((c) -> configured.put(c.countryCode(), c));
		List<CountryView> countries = new ArrayList<>();
		for (CountryInfo info : this.reference.findEnabledCountries()) {
			CountrySmsConfig cfg = configured.remove(info.code());
			countries.add(countryView(info.code(), info.name(languageCode), true, cfg, byId));
		}
		for (CountrySmsConfig cfg : configured.values()) {
			CountryInfo info = this.reference.findCountry(cfg.countryCode()).orElse(null);
			countries.add(countryView(cfg.countryCode(), (info != null) ? info.name(languageCode) : cfg.countryCode(),
					info != null && info.enabled(), cfg, byId));
		}
		return new Overview(providerViews, countries, limitViews(null), this.smsSettings.denyPrefixes(),
				SmsLimitKeys.BASELINE_DENY_PREFIXES);
	}

	private CountryView countryView(String code, String name, boolean countryEnabled, CountrySmsConfig cfg,
			Map<String, ProviderView> byId) {
		List<String> problems = new ArrayList<>();
		List<String> ids = (cfg != null) ? cfg.providerIds() : List.of();
		boolean signin = cfg != null && cfg.signinEnabled();
		if (signin) {
			if (!countryEnabled) {
				problems.add("country_not_enabled");
			}
			if (ids.isEmpty()) {
				problems.add("no_provider");
			}
			for (String id : ids) {
				ProviderView p = byId.get(id);
				if (p == null || !p.ready()) {
					problems.add("provider_not_ready:" + id);
				}
			}
		}
		boolean ready = signin && problems.isEmpty();
		return new CountryView(code, name, countryEnabled, signin, ids, (cfg != null) ? cfg.senderId() : null, ready, problems,
				limitViews(code));
	}

	private ProviderView view(SmsProviderConfig p) {
		List<String> problems = this.providers.validate(p.kind(), p.config());
		List<String> missing = this.providers.missingSecrets(p);
		// a credential written as a literal (it cannot be saved any more) is never shown: only references and harmless headers are
		JsonNode shown = (p.kind() == Kind.HTTP_GATEWAY) ? GatewaySmsAdapter.redacted(p.config(), this.json) : p.config();
		return new ProviderView(p.id(), p.kind(), p.displayName(), p.enabled(), shown, p.webhookMode(), p.webhookHeader(),
				p.webhookSecretRef(), missing, problems, p.enabled() && problems.isEmpty() && missing.isEmpty(), p.updatedAt());
	}

	/** The effective limits (at the country when given: its own overrides applied). */
	List<LimitView> limitViews(String countryCode) {
		List<LimitView> out = new ArrayList<>();
		for (SmsLimitKeys k : SmsLimitKeys.values()) {
			if (countryCode != null && !k.perCountry()) {
				continue;
			}
			out.add(new LimitView(k.key(), this.smsSettings.limit(k, countryCode), k.min(), k.max(), k.defaultValue(), k.perCountry()));
		}
		return out;
	}

	@Transactional(readOnly = true)
	public Summary summary(int hours) {
		int h = Math.max(1, Math.min(168, hours));
		Instant since = this.clock.instant().minus(Duration.ofHours(h));
		return new Summary(since, h, this.ledger.statusCounts(since), this.ledger.errorCounts(since), alertViews(true, 50));
	}

	@Transactional(readOnly = true)
	public List<AlertView> alertViews(boolean openOnly, int limit) {
		return this.alerts.list(openOnly, limit)
			.stream()
			.map((a) -> new AlertView(a.id(), a.kind(), a.countryCode(), a.providerId(), a.windowStart(), a.firstSeenAt(),
					a.lastSeenAt(), a.occurrences(), a.acknowledgedAt()))
			.toList();
	}

	// ------------------------------------------------------------------ writes

	/** Creates or replaces a provider. Never accepts a secret value: a credential is the name of an environment variable. */
	@Transactional
	public ProviderView saveProvider(String id, Kind kind, String displayName, boolean enabled, JsonNode config,
			WebhookMode webhookMode, String webhookHeader, String webhookSecretRef, UUID actorId) {
		if (id == null || !PROVIDER_ID.matcher(id).matches()) {
			throw ApiException.badRequest("sms.provider_id_invalid");
		}
		if (displayName == null || displayName.isBlank() || displayName.length() > 80) {
			throw ApiException.badRequest("sms.provider_invalid").with("problems", List.of("display_name_invalid"));
		}
		List<String> problems = new ArrayList<>(this.providers.validate(kind, config));
		WebhookMode mode = (webhookMode != null) ? webhookMode : WebhookMode.NONE;
		if (mode == WebhookMode.NONE) {
			if (webhookSecretRef != null || webhookHeader != null) {
				problems.add("webhook_not_configured");
			}
		}
		else {
			if (!SmsSecrets.validName(webhookSecretRef)) {
				problems.add("webhook_secret_ref_invalid");
			}
			if (webhookHeader == null || !HEADER.matcher(webhookHeader).matches()) {
				problems.add("webhook_header_invalid");
			}
		}
		if (!problems.isEmpty()) {
			throw ApiException.badRequest("sms.provider_invalid").with("problems", problems);
		}
		SmsProviderConfig existing = this.store.provider(id).orElse(null);
		if (existing != null && existing.kind() != kind) {
			throw ApiException.conflict("sms.provider_kind_fixed");
		}
		if (!enabled && existing != null && existing.enabled() && inUseByEnabledCountry(id)) {
			throw ApiException.conflict("sms.provider_in_use");
		}
		this.store.saveProvider(new SmsProviderConfig(id, kind, displayName.trim(), enabled, config, mode,
				(mode == WebhookMode.NONE) ? null : webhookHeader, (mode == WebhookMode.NONE) ? null : webhookSecretRef,
				this.clock.instant()), actorId);
		this.providers.evict(id);
		// which fields changed, by name only: never a value, a URL or a header
		List<String> changed = new ArrayList<>();
		if (existing == null || !existing.displayName().equals(displayName.trim())) {
			changed.add("displayName");
		}
		if (existing == null || existing.enabled() != enabled) {
			changed.add("enabled");
		}
		if (existing == null || !existing.config().equals(config)) {
			changed.add("config");
		}
		if (existing == null || existing.webhookMode() != mode) {
			changed.add("webhookMode");
		}
		String header = (mode == WebhookMode.NONE) ? null : webhookHeader;
		String secretRef = (mode == WebhookMode.NONE) ? null : webhookSecretRef;
		if (existing == null || !java.util.Objects.equals(existing.webhookHeader(), header)) {
			changed.add("webhookHeader");
		}
		if (existing == null || !java.util.Objects.equals(existing.webhookSecretRef(), secretRef)) {
			changed.add("webhookSecretRef");
		}
		this.audit.record(AuditEntry.of("sms.provider.save", AuditOutcome.SUCCESS)
			.metadata("providerId", id)
			.metadata("kind", kind.name())
			.metadata("enabled", enabled)
			.metadata("created", existing == null)
			.metadata("changed", changed));
		return view(this.store.provider(id).orElseThrow());
	}

	private boolean inUseByEnabledCountry(String providerId) {
		return this.store.countries().stream().anyMatch((c) -> c.signinEnabled() && c.providerIds().contains(providerId));
	}

	/**
	 * Sets a country's routing and its per-country limits. {@code limits} maps a limit key to a value, or to null to remove the
	 * country's own value (the platform value applies again); values go through the settings service, whose schema and guard
	 * refuse anything weaker than the safe bound.
	 */
	@Transactional
	public CountryView saveCountry(String countryCode, boolean signinEnabled, List<String> providerIds, String senderId,
			Map<String, Integer> limits, UUID actorId, String languageCode) {
		String code = (countryCode != null) ? countryCode.toUpperCase(Locale.ROOT) : "";
		CountryInfo info = this.reference.findCountry(code).orElseThrow(() -> ApiException.notFound("sms.country_unknown"));
		if (!signinEnabled && code.equals(this.countries.platformDefault().code())) {
			// nobody could sign in with a code: the platform default country always sends them
			throw ApiException.conflict("sms.default_country_required");
		}
		List<String> ids = (providerIds != null) ? providerIds : List.of();
		if (ids.size() > MAX_PROVIDERS_PER_COUNTRY || ids.stream().distinct().count() != ids.size()) {
			throw ApiException.badRequest("sms.country_invalid").with("problems", List.of("providers_invalid"));
		}
		String sender = (senderId == null || senderId.isBlank()) ? null : senderId.trim();
		if (sender != null && !SENDER_ID.matcher(sender).matches()) {
			throw ApiException.badRequest("sms.country_invalid").with("problems", List.of("sender_id_invalid"));
		}
		List<String> problems = new ArrayList<>();
		for (String id : ids) {
			SmsProviderConfig p = this.store.provider(id).orElse(null);
			if (p == null) {
				problems.add("provider_unknown:" + id);
			}
			else if (signinEnabled && !view(p).ready()) {
				problems.add("provider_not_ready:" + id);
			}
		}
		if (signinEnabled) {
			if (!info.enabled()) {
				problems.add("country_not_enabled");
			}
			if (ids.isEmpty()) {
				problems.add("no_provider");
			}
		}
		if (!problems.isEmpty()) {
			throw ApiException.badRequest("sms.country_invalid").with("problems", problems);
		}
		this.store.saveCountry(new CountrySmsConfig(code, signinEnabled, ids, sender), actorId);
		List<String> changedLimits = new ArrayList<>();
		if (limits != null) {
			for (Map.Entry<String, Integer> e : limits.entrySet()) {
				SmsLimitKeys key = SmsLimitKeys.ofKey(e.getKey());
				if (key == null || !key.perCountry()) {
					throw ApiException.badRequest("sms.limit_unknown");
				}
				SettingScope scope = SettingScope.country(code);
				if (e.getValue() == null) {
					this.settings.clear(key.key(), scope, actorId);
				}
				else {
					this.settings.set(key.key(), scope, this.json.valueToTree(e.getValue()), actorId);
				}
				changedLimits.add(key.key());
			}
		}
		this.audit.record(AuditEntry.of("sms.country.save", AuditOutcome.SUCCESS)
			.metadata("country", code)
			.metadata("signinEnabled", signinEnabled)
			.metadata("providers", ids)
			.metadata("limits", changedLimits));
		return overview(languageCode).countries().stream().filter((c) -> c.countryCode().equals(code)).findFirst().orElseThrow();
	}

	/** Sets platform-wide limits (key to value). The settings service refuses a value outside the safe bound. */
	@Transactional
	public List<LimitView> savePlatformLimits(Map<String, Integer> values, UUID actorId) {
		List<String> changed = new ArrayList<>();
		for (Map.Entry<String, Integer> e : values.entrySet()) {
			SmsLimitKeys key = SmsLimitKeys.ofKey(e.getKey());
			if (key == null || e.getValue() == null) {
				throw ApiException.badRequest("sms.limit_unknown");
			}
			this.settings.set(key.key(), SettingScope.platform(), this.json.valueToTree(e.getValue()), actorId);
			changed.add(key.key());
		}
		this.audit.record(AuditEntry.of("sms.limits.save", AuditOutcome.SUCCESS).metadata("limits", changed));
		return limitViews(null);
	}

	/** Replaces the platform deny list (the baseline is added back by the guard's rule: a list without it is refused). */
	@Transactional
	public List<String> saveDenyPrefixes(List<String> prefixes, UUID actorId) {
		this.settings.set(SmsLimitKeys.DENY_PREFIXES, SettingScope.platform(), this.json.valueToTree(prefixes), actorId);
		this.audit.record(AuditEntry.of("sms.deny_prefixes.save", AuditOutcome.SUCCESS).metadata("count", prefixes.size()));
		return this.smsSettings.denyPrefixes();
	}

	@Transactional
	public void acknowledgeAlert(UUID alertId, UUID actorId) {
		SmsAlerts.Alert alert = this.alerts.find(alertId).orElseThrow(() -> ApiException.notFound("sms.alert_unknown"));
		if (this.alerts.acknowledge(alertId, actorId)) {
			this.audit.record(AuditEntry.of("sms.alert.acknowledge", AuditOutcome.SUCCESS)
				.metadata("alertId", alertId.toString())
				.metadata("kind", alert.kind()));
		}
	}

}

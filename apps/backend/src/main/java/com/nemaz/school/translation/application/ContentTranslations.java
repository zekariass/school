package com.nemaz.school.translation.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tenancy.CountryContext;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.FeatureService;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.translation.ContentTranslator;
import com.nemaz.school.translation.TranslationArea;
import com.nemaz.school.translation.TranslationProvider;
import com.nemaz.school.translation.TranslationProvider.TranslationException;
import com.nemaz.school.translation.TranslationProvider.TranslationRequest;
import com.nemaz.school.system.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** The one implementation of {@link ContentTranslator}: see the interface for the rules. */
@Service
class ContentTranslations implements ContentTranslator {

	private static final Logger log = LoggerFactory.getLogger(ContentTranslations.class);

	/** Provider calls per user and hour (a cached translation is free). */
	static final int CALLS_PER_HOUR = 60;

	/** The platform/country setting that bounds provider calls per school and day (the cost bound). */
	static final String SCHOOL_DAILY_KEY = "translation.school_daily_provider_calls";

	private static final Pattern LANGUAGE = Pattern.compile("^[a-z]{2,3}(-[a-z0-9]{2,8})?$");

	private final JdbcClient jdbc;

	private final ObjectProvider<TranslationProvider> providers;

	private final CountryResolver countries;

	private final SettingsService settings;

	private final FeatureService features;

	private final RateLimiter limiter;

	private final Clock clock;

	ContentTranslations(JdbcClient jdbc, ObjectProvider<TranslationProvider> providers, CountryResolver countries,
			SettingsService settings, FeatureService features, RateLimiter limiter, Clock clock) {
		this.jdbc = jdbc;
		this.providers = providers;
		this.countries = countries;
		this.settings = settings;
		this.features = features;
		this.limiter = limiter;
		this.clock = clock;
	}

	private TranslationProvider provider() {
		return this.providers.orderedStream().filter(TranslationProvider::available).findFirst().orElse(null);
	}

	@Override
	public String providerName() {
		TranslationProvider provider = provider();
		return (provider != null) ? provider.name() : null;
	}

	@Override
	public boolean enabled(TranslationArea area, UUID schoolId) {
		return schoolId != null && provider() != null && switchedOn(area, schoolId)
				&& this.features.isEnabled(area.featureKey(), schoolId);
	}

	private boolean switchedOn(TranslationArea area, UUID schoolId) {
		return this.settings.getBoolean(area.settingKey(), SettingScope.school(schoolId));
	}

	/** The languages a reader may ask for: those of the school's country (D42), its default language first. */
	List<String> offeredLanguages(UUID schoolId) {
		CountryContext country = this.countries.forSchool(schoolId);
		List<String> codes = new ArrayList<>(country.languageCodes());
		Collections.sort(codes);
		String first = country.defaultLanguageCode();
		if (first != null && codes.remove(first)) {
			codes.addFirst(first);
		}
		return List.copyOf(codes);
	}

	/** The reader's own UI language when the country lists it, else the country's default language. */
	String defaultTarget(CurrentUser user, List<String> offered) {
		String own = (user.locale() != null) ? user.locale().getLanguage().toLowerCase(Locale.ROOT) : null;
		if (own != null && offered.contains(own)) {
			return own;
		}
		return offered.isEmpty() ? null : offered.getFirst();
	}

	@Override
	public Translation translate(CurrentUser user, TranslationJob job) {
		if (job.schoolId() == null || !switchedOn(job.area(), job.schoolId())) {
			throw ApiException.forbidden(job.area().disabledCode());
		}
		String target = target(user, job.schoolId(), job.requestedLanguage());
		if (job.fields().stream().allMatch((f) -> f.text() == null || f.text().isBlank())) {
			throw ApiException.badRequest("translation.empty");
		}
		String source = normalize(job.sourceLanguage());
		if (target.equals(source)) {
			return new Translation(texts(job), source, target, false, null, true);
		}
		List<String> results = new ArrayList<>(Collections.nCopies(job.fields().size(), null));
		List<Integer> missing = new ArrayList<>();
		String provider = null;
		String detected = null;
		for (int i = 0; i < job.fields().size(); i++) {
			Field field = job.fields().get(i);
			if (field.text() == null || field.text().isBlank()) {
				continue;
			}
			Cached hit = cached(job, field, target);
			if (hit == null) {
				missing.add(i);
				continue;
			}
			results.set(i, hit.text());
			provider = hit.provider();
			detected = (detected != null) ? detected : hit.sourceLanguage();
		}
		boolean cached = missing.isEmpty();
		if (!missing.isEmpty()) {
			TranslationProvider adapter = provider();
			if (adapter == null) {
				throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "translation.unavailable");
			}
			Set<String> names = TextMasking.nameTokens(namesOf(job.maskUserIds()));
			for (int i : missing) {
				Field field = job.fields().get(i);
				spend(user, job.schoolId());
				TextMasking.Masked masked = TextMasking.mask(field.text(), names);
				TranslationProvider.Translated answer;
				try {
					answer = adapter.translateDetecting(new TranslationRequest(masked.text(), source, target));
				}
				catch (TranslationException | RuntimeException ex) {
					log.warn("Translation provider {} failed: {}", adapter.name(), ex.getClass().getSimpleName());
					throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "translation.unavailable");
				}
				String restored = (answer != null) ? masked.restore(answer.text()) : null;
				if (restored == null || restored.isBlank()) {
					log.warn("Translation provider {} answered without the text's placeholders", adapter.name());
					throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "translation.unavailable");
				}
				String stated = (source != null) ? source : known(normalize(answer.detectedSourceLanguage()));
				if (target.equals(stated)) {
					// the provider found the text already in the reader's language: nothing to label, nothing to cache
					restored = field.text();
				}
				else {
					store(job, field, stated, target, restored, adapter.name());
				}
				results.set(i, restored);
				provider = adapter.name();
				detected = (detected != null) ? detected : stated;
			}
		}
		String shownSource = (source != null) ? source : detected;
		boolean machine = !target.equals(shownSource);
		return new Translation(Collections.unmodifiableList(results), shownSource, target, machine, machine ? provider : null,
				cached);
	}

	/** One provider call against the caller's hourly and the school's daily allowance; both fail closed (they bound cost). */
	private void spend(CurrentUser user, UUID schoolId) {
		this.limiter.consume("translation-user", user.userId().toString(), CALLS_PER_HOUR, Duration.ofHours(1),
				"translation.rate_limited", RateLimiter.FailureMode.CLOSED);
		int perDay = this.settings.getInt(SCHOOL_DAILY_KEY, SettingScope.school(schoolId)).orElse(0);
		if (perDay <= 0) {
			// 0 stops provider calls (cached translations are still served)
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "translation.unavailable");
		}
		this.limiter.consume("translation-school-day", schoolId.toString(), perDay, Duration.ofDays(1),
				"translation.school_limit_reached", RateLimiter.FailureMode.CLOSED);
	}

	@Override
	public String target(CurrentUser user, UUID schoolId, String requested) {
		List<String> offered = offeredLanguages(schoolId);
		if (requested == null || requested.isBlank()) {
			String fallback = defaultTarget(user, offered);
			if (fallback == null) {
				throw ApiException.unprocessable("translation.language_not_offered");
			}
			return fallback;
		}
		String code = normalize(requested);
		if (code == null || !LANGUAGE.matcher(code).matches() || known(code) == null) {
			throw ApiException.badRequest("translation.language_invalid");
		}
		if (!offered.contains(code)) {
			throw ApiException.unprocessable("translation.language_not_offered");
		}
		return code;
	}

	private static String normalize(String code) {
		return (code == null || code.isBlank()) ? null : code.strip().toLowerCase(Locale.ROOT);
	}

	/** The code when it is a row of {@code languages} (the cache's foreign key), else null. */
	private String known(String code) {
		if (code == null) {
			return null;
		}
		boolean exists = this.jdbc.sql("select exists (select 1 from languages where code = :c)")
			.param("c", code)
			.query(Boolean.class)
			.single();
		return exists ? code : null;
	}

	private static List<String> texts(TranslationJob job) {
		List<String> texts = new ArrayList<>();
		for (Field field : job.fields()) {
			texts.add((field.text() == null || field.text().isBlank()) ? null : field.text());
		}
		return Collections.unmodifiableList(texts);
	}

	private record Cached(String text, String sourceLanguage, String provider) {

		@Override
		public String toString() {
			return "Cached[redacted]";
		}

	}

	private Cached cached(TranslationJob job, Field field, String target) {
		return this.jdbc.sql("""
				select translated_text, source_language_code, provider from content_translations
				where source_type = :type and source_id = :source and source_field = :field and target_language_code = :target
				  and source_hash = :hash""")
			.param("type", job.sourceType().name())
			.param("source", job.sourceId())
			.param("field", field.name())
			.param("target", target)
			.param("hash", sha256(field.text()))
			.query((rs, i) -> new Cached(rs.getString("translated_text"), rs.getString("source_language_code"),
					rs.getString("provider")))
			.optional()
			.orElse(null);
	}

	private void store(TranslationJob job, Field field, String source, String target, String text, String provider) {
		this.jdbc.sql("""
				insert into content_translations (id, source_type, source_id, source_field, source_hash, source_language_code,
				                                  target_language_code, translated_text, is_machine, provider, created_at)
				values (:id, :type, :source, :field, :hash, :src, :target, :text, true, :provider, :now)
				on conflict (source_type, source_id, source_field, target_language_code, source_hash) do nothing""")
			.param("id", Ids.newId())
			.param("type", job.sourceType().name())
			.param("source", job.sourceId())
			.param("field", field.name())
			.param("hash", sha256(field.text()))
			.param("src", source)
			.param("target", target)
			.param("text", text)
			.param("provider", provider)
			.param("now", Timestamp.from(this.clock.instant()))
			.update();
	}

	/** Given, middle, family and display names of the users (students tied to the item). */
	private List<String> namesOf(Collection<UUID> userIds) {
		if (userIds.isEmpty()) {
			return List.of();
		}
		List<String> names = new ArrayList<>();
		this.jdbc.sql("select given_name, middle_name, family_name, display_name from users where id in (:ids)")
			.param("ids", Set.copyOf(userIds))
			.query((rs, i) -> {
				for (String column : List.of("given_name", "middle_name", "family_name", "display_name")) {
					String value = rs.getString(column);
					if (value != null) {
						names.add(value);
					}
				}
				return 0;
			})
			.list();
		return names;
	}

	@Override
	public void forget(SourceType type, Collection<UUID> sourceIds) {
		if (sourceIds.isEmpty()) {
			return;
		}
		this.jdbc.sql("delete from content_translations where source_type = :type and source_id in (:ids)")
			.param("type", type.name())
			.param("ids", Set.copyOf(sourceIds))
			.update();
	}

	static String sha256(String text) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}

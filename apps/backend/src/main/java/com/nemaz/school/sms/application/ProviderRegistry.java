package com.nemaz.school.sms.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.nemaz.school.communications.SmsAdapter;
import com.nemaz.school.sms.domain.SmsProviderConfig;
import com.nemaz.school.sms.infrastructure.AfricasTalkingSmsAdapter;
import com.nemaz.school.sms.infrastructure.GatewaySmsAdapter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;

/**
 * The providers an administrator configured, as ready adapters. Rows are read again after a few seconds (so a change made on
 * another instance applies everywhere) and at once on this instance when the console saves one. Adapters are the
 * {@link SmsAdapter} implementations of the module, built from a row; nothing is a bean per provider.
 */
@Component
public class ProviderRegistry {

	private static final Duration TTL = Duration.ofSeconds(10);

	private record Entry(Instant loadedAt, Instant updatedAt, SmsProviderConfig config, SmsAdapter adapter, boolean valid) {
	}

	private final SmsConfigStore store;

	private final SmsSecrets secrets;

	private final OutboundUrlPolicy urls;

	private final JsonMapper json;

	private final Clock clock;

	private final Map<String, Entry> cache = new ConcurrentHashMap<>();

	ProviderRegistry(SmsConfigStore store, SmsSecrets secrets, OutboundUrlPolicy urls, JsonMapper json, Clock clock) {
		this.store = store;
		this.secrets = secrets;
		this.urls = urls;
		this.json = json;
		this.clock = clock;
	}

	/** The provider's row (cached for a few seconds), empty when it does not exist. */
	public Optional<SmsProviderConfig> config(String id) {
		return entry(id).map(Entry::config);
	}

	/** The adapter of an ENABLED provider, empty when it does not exist or is switched off. */
	public Optional<SmsAdapter> adapter(String id) {
		// a row that is enabled but no longer valid (a sandbox, a literal credential, an unknown key: written by hand or before a rule
		// existed) never sends
		return entry(id).filter((e) -> e.config().enabled() && e.valid()).map(Entry::adapter);
	}

	/** Forgets one provider (after the console saved it): the others, and the requests in flight to them, are not touched. */
	public void evict(String id) {
		Entry gone = this.cache.remove(id);
		if (gone != null) {
			closeQuietly(gone.adapter());
		}
	}

	/** Forgets everything that was loaded (tests; a change of the whole configuration). */
	public void evict() {
		// the replaced adapters stop taking new requests (the ones in flight finish) and release their connection resources
		this.cache.values().forEach((e) -> closeQuietly(e.adapter()));
		this.cache.clear();
	}

	private static void closeQuietly(SmsAdapter adapter) {
		if (adapter instanceof AutoCloseable closeable) {
			try {
				closeable.close();
			}
			catch (Exception ex) {
				// nothing to do: it is being dropped
			}
		}
	}

	private Optional<Entry> entry(String id) {
		Entry cached = this.cache.get(id);
		Instant now = this.clock.instant();
		if (cached != null && Duration.between(cached.loadedAt(), now).compareTo(TTL) < 0) {
			return Optional.of(cached);
		}
		Optional<SmsProviderConfig> row = this.store.provider(id);
		if (row.isEmpty()) {
			Entry gone = this.cache.remove(id);
			if (gone != null) {
				closeQuietly(gone.adapter());
			}
			return Optional.empty();
		}
		SmsProviderConfig config = row.get();
		if (cached != null && cached.updatedAt().equals(config.updatedAt())) {
			Entry refreshed = new Entry(now, cached.updatedAt(), config, cached.adapter(), cached.valid());
			this.cache.put(id, refreshed);
			return Optional.of(refreshed);
		}
		Entry fresh = new Entry(now, config.updatedAt(), config, build(config), validate(config.kind(), config.config()).isEmpty());
		Entry replaced = this.cache.put(id, fresh);
		if (replaced != null) {
			closeQuietly(replaced.adapter());
		}
		return Optional.of(fresh);
	}

	private SmsAdapter build(SmsProviderConfig config) {
		return switch (config.kind()) {
			case HTTP_GATEWAY -> new GatewaySmsAdapter(config.id(), config.config(), this.secrets, this.urls, this.json);
			case AFRICASTALKING -> new AfricasTalkingSmsAdapter(config.id(), config.config(), this.secrets, this.urls, this.json);
		};
	}

	/** Everything wrong with a provider's configuration, as short stable codes (empty: usable). Never echoes a value. */
	public List<String> validate(SmsProviderConfig.Kind kind, JsonNode config) {
		return switch (kind) {
			case HTTP_GATEWAY -> GatewaySmsAdapter.validate(config, this.urls);
			case AFRICASTALKING -> AfricasTalkingSmsAdapter.validate(config, this.urls);
		};
	}

	/** The secret references a provider's configuration and webhook name. */
	public List<String> secretNames(SmsProviderConfig provider) {
		List<String> names = new ArrayList<>((provider.kind() == SmsProviderConfig.Kind.HTTP_GATEWAY)
				? GatewaySmsAdapter.secretNames(provider.config()) : AfricasTalkingSmsAdapter.secretNames(provider.config()));
		if (provider.webhookSecretRef() != null) {
			names.add(provider.webhookSecretRef());
		}
		return names;
	}

	/** The secret references of the provider that are not set in this environment (names only, never values). */
	public List<String> missingSecrets(SmsProviderConfig provider) {
		return secretNames(provider).stream().filter((n) -> this.secrets.resolve(n).isEmpty()).distinct().toList();
	}

}

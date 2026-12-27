package com.nemaz.school.notifications.infrastructure;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.nemaz.school.notifications.domain.PushReceiptSource;
import com.nemaz.school.notifications.domain.PushSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Selects the push providers. Phones: {@code school.push.provider} is {@code expo} (the Expo push service) or
 * {@code log} (local and test profiles, or anywhere with {@code school.push.allow-log=true}); no provider means the
 * application does not start, since users would silently never get pushes. Browsers: Web Push is on only when a
 * VAPID key pair is configured ({@code school.push.webpush.*}); a malformed pair stops the start.
 */
@Configuration(proxyBeanMethods = false)
class PushConfig {

	private static final Logger log = LoggerFactory.getLogger(PushConfig.class);

	private static final Set<String> LOG_PROFILES = Set.of("local", "test");

	@Bean
	WebPushSettings webPushSettings(PushProperties props) {
		PushProperties.WebPush web = props.webpush();
		if (!web.enabled()) {
			return WebPushSettings.off();
		}
		Vapid vapid = new Vapid(web.vapidPublicKey(), web.vapidPrivateKey(), web.subject());
		return new WebPushSettings(true, vapid.publicKey(), List.copyOf(web.allowedHosts()));
	}

	/**
	 * The senders and, for Expo, the receipt reader behind them (the same object, kept in a holder so that only the
	 * router is a {@link PushSender} bean).
	 */
	@Bean
	PushProviders pushProviders(PushProperties props, Environment environment, JsonMapper json, Clock clock,
			WebPushSettings webPush) {
		List<PushSender> senders = new ArrayList<>();
		PushReceiptSource receipts = null;
		if (webPush.enabled()) {
			// first, so that a browser subscription is never handed to the phone sender
			senders.add(new WebPushSender(props.webpush(), json, clock));
		}
		String provider = props.provider();
		if ("expo".equalsIgnoreCase(provider)) {
			ExpoPushSender expo = new ExpoPushSender(props.expo(), json);
			senders.add(expo);
			receipts = expo;
		}
		else if ("log".equalsIgnoreCase(provider)) {
			boolean devProfile = environment.matchesProfiles(LOG_PROFILES.toArray(String[]::new));
			if (!devProfile && !props.allowLog()) {
				throw new IllegalStateException("school.push.provider=log is only allowed in the local and test "
						+ "profiles; set school.push.allow-log=true to use it elsewhere (never in production)");
			}
			if (!devProfile) {
				log.warn("Push notifications are only written to the log (school.push.allow-log=true)");
			}
			senders.add(new LoggingPushSender());
		}
		else {
			throw new IllegalStateException(
					"No push provider configured: set school.push.provider (SCHOOL_PUSH_PROVIDER; supported: expo, log)");
		}
		return new PushProviders(new RoutingPushSender(senders), receipts);
	}

	@Bean
	PushSender pushSender(PushProviders providers) {
		return providers.sender();
	}

	/** Present only with the Expo provider. */
	@Bean
	PushReceiptSource pushReceiptSource(PushProviders providers) {
		return providers.receipts();
	}

	record PushProviders(PushSender sender, PushReceiptSource receipts) {
	}

}

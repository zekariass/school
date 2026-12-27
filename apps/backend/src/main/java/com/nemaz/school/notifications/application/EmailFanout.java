package com.nemaz.school.notifications.application;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.identity.UserDirectory;
import com.nemaz.school.identity.UserDirectory.UserPreferences;
import com.nemaz.school.identity.UserDirectory.VerifiedContacts;
import com.nemaz.school.notifications.domain.NotificationRow;
import com.nemaz.school.notifications.domain.NotificationType;
import com.nemaz.school.notifications.infrastructure.DeliveryStore;
import com.nemaz.school.notifications.infrastructure.NotificationEmailProperties;
import com.nemaz.school.notifications.infrastructure.NotificationTypeStore;
import com.nemaz.school.notifications.infrastructure.PreferenceStore;
import com.nemaz.school.system.EmailOutbox;
import com.nemaz.school.system.EmailOutbox.OutboxEmail;
import com.nemaz.school.system.EmailOutbox.Queued;
import com.nemaz.school.system.EmailTemplate;

import org.springframework.stereotype.Component;

/**
 * The EMAIL channel of notifications (D77). It follows the push rules where they make sense, and differs where e-mail differs:
 * <ol>
 * <li>Only types that offer it ({@code notification_types.email_offered}); announcements have their own e-mail channel and
 * moderation, safeguarding and messaging notices stay in the app, so nothing is e-mailed twice or by surprise.</li>
 * <li><b>Off by default for every type.</b> The person's stored choice wins. The two account-security types
 * ({@code SIGN_IN_CHANGED}, {@code SIGN_IN_NEW_DEVICE}: on by default, cannot be disabled) always go, to the verified address of the
 * account when it has one.</li>
 * <li>No verified address (or a managed student account): SUPPRESSED (NO_EMAIL). An address the provider reported undeliverable:
 * SUPPRESSED (UNDELIVERABLE). Over {@code school.mail.notification-daily-cap} in 24 hours: SUPPRESSED (RATE_CAP; security notices
 * are exempt).</li>
 * <li><b>Quiet hours do not apply</b>: an e-mail waits in the mailbox and does not wake anybody; they are a push rule.</li>
 * <li>The e-mail carries the notification's rendered title and body only (the texts are generic by the rules of every module:
 * never post or message text, a child's name or a moderation reason), a link to the notification list of the app, and a footer
 * saying how to change the setting. It is queued in the durable e-mail outbox (dedupe key {@code notification:<id>}), so a
 * redelivered event sends one e-mail.</li>
 * </ol>
 */
@Component
class EmailFanout {

	private static final int WINDOW_HOURS = 24;

	private final NotificationTypeStore types;

	private final PreferenceStore preferences;

	private final DeliveryStore deliveries;

	private final UserDirectory users;

	private final EmailOutbox outbox;

	private final NotificationRenderer renderer;

	private final NotificationEmailProperties props;

	private final Clock clock;

	EmailFanout(NotificationTypeStore types, PreferenceStore preferences, DeliveryStore deliveries, UserDirectory users,
			EmailOutbox outbox, NotificationRenderer renderer, NotificationEmailProperties props, Clock clock) {
		this.types = types;
		this.preferences = preferences;
		this.deliveries = deliveries;
		this.users = users;
		this.outbox = outbox;
		this.renderer = renderer;
		this.props = props;
		this.clock = clock;
	}

	void fanOut(List<NotificationRow> rows) {
		if (rows.isEmpty()) {
			return;
		}
		Set<UUID> userIds = rows.stream().map(NotificationRow::userId).collect(Collectors.toSet());
		Map<UUID, UserPreferences> userPrefs = this.users.preferences(userIds);
		Map<UUID, VerifiedContacts> contacts = null;
		Map<String, NotificationType> typeCache = new HashMap<>();
		Map<String, Map<UUID, Boolean>> choiceCache = new HashMap<>();
		for (NotificationRow row : rows) {
			NotificationType type = typeCache.computeIfAbsent(row.typeCode(), (code) -> this.types.find(code).orElse(null));
			if (type == null || !type.emailOffered()) {
				continue;
			}
			Map<UUID, Boolean> choices = choiceCache.computeIfAbsent(row.typeCode(),
					(code) -> this.preferences.channelChoices(code, NotificationType.EMAIL, userIds));
			boolean byDefault = type.defaultEnabled(NotificationType.EMAIL);
			boolean wanted = type.emailLocked() || choices.getOrDefault(row.userId(), byDefault);
			if (!wanted) {
				if (byDefault) {
					this.deliveries.insertSuppressedEmail(row.id(), "PREFERENCE", this.clock.instant());
				}
				continue;
			}
			if (contacts == null) {
				contacts = this.users.verifiedContactsOf(userIds);
			}
			VerifiedContacts contact = contacts.get(row.userId());
			if (contact == null || contact.email() == null || !contact.activeStandardAccount()) {
				this.deliveries.insertSuppressedEmail(row.id(), "NO_EMAIL", this.clock.instant());
				continue;
			}
			int cap = this.props.notificationDailyCap();
			if (!type.emailLocked() && cap > 0
					&& this.outbox.recentCount(row.userId(), EmailTemplate.NOTIFICATION, WINDOW_HOURS) >= cap) {
				this.deliveries.insertSuppressedEmail(row.id(), "RATE_CAP", this.clock.instant());
				continue;
			}
			UserPreferences prefs = userPrefs.get(row.userId());
			Locale locale = this.renderer.localeOf((prefs != null) ? prefs.languageCode() : null);
			String body = (row.body() != null && !row.body().isBlank()) ? row.body() : row.title();
			Queued queued = this.outbox.enqueue(new OutboxEmail("notification:" + row.id(), EmailTemplate.NOTIFICATION,
					List.of(row.title(), body, link(locale)), contact.email(), row.userId(), locale.toLanguageTag(),
					"NOTIFICATION", row.id()));
			if (queued == Queued.UNDELIVERABLE) {
				this.deliveries.insertSuppressedEmail(row.id(), "UNDELIVERABLE", this.clock.instant());
			}
		}
	}

	/**
	 * The notification list of the web app: the web resolves what a notification opens (its school, its child) from the item
	 * itself, so a raw {@code data.path} is not a link that works in a browser.
	 */
	private String link(Locale locale) {
		String base = this.props.appUrl().replaceAll("/+$", "");
		return base.isEmpty() ? "" : base + "/" + locale.getLanguage() + "/notifications";
	}

}

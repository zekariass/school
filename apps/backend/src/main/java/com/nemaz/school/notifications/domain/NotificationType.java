package com.nemaz.school.notifications.domain;

import java.util.List;

/**
 * A row of {@code notification_types} (data, not an enum: R-26). {@code deferInQuietHours}: a push inside the
 * recipient's quiet hours waits for their end instead of being dropped. {@code urgentOverridesPreferences}: an URGENT
 * notification of the type is pushed even when the recipient switched the type's push off (in-app is always on).
 * {@code emailOffered}: the type can go by e-mail through the generic EMAIL channel (false for announcements, which have their own
 * e-mail channel, and for moderation, safeguarding and messaging notices that stay in the app).
 */
public record NotificationType(String code, String category, List<String> defaultChannels, boolean canBeUrgent,
		boolean userCanDisable, boolean deferInQuietHours, boolean urgentOverridesPreferences, boolean emailOffered) {

	public static final String IN_APP = "IN_APP";

	public static final String PUSH = "PUSH";

	public static final String EMAIL = "EMAIL";

	public boolean defaultEnabled(String channel) {
		return this.defaultChannels.contains(channel);
	}

	/**
	 * The person cannot switch the EMAIL channel of this type off: it is on by default and the type cannot be disabled (the
	 * account-security notices). For every other type e-mail is the person's own choice, off until they switch it on.
	 */
	public boolean emailLocked() {
		return this.emailOffered && !this.userCanDisable && defaultEnabled(EMAIL);
	}

}

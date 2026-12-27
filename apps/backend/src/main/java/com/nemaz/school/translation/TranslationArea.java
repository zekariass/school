package com.nemaz.school.translation;

/**
 * The areas whose teacher- and school-written text a reader may have machine translated, each with its own per-school switch
 * (default off, {@code R__20_definitions.sql}) and the feature flag of its module. Children's own work (portfolios) and
 * safeguarding or moderation text are deliberately not areas.
 *
 * @param featureKey the module's feature flag ({@code feature_definitions})
 * @param settingKey the per-school switch (boolean, default false)
 * @param disabledCode the 403 problem code while the switch is off
 */
public enum TranslationArea {

	/** Posts, comments and story captions. */
	FEED("feed", "feed.translation.enabled", "feed.translation_disabled"),
	/** Messages (never of a DIRECT conversation between an adult and a student). */
	MESSAGING("messaging", "messaging.translation.enabled", "messaging.translation_disabled"),
	/** Announcements without a human translation in the reader's language. */
	ANNOUNCEMENTS("announcements", "announcements.translation.enabled", "announcement.translation_disabled"),
	/** Titles and descriptions of school, campus, grade and class events (never parent meetings or personal events). */
	CALENDAR("calendar", "calendar.translation.enabled", "event.translation_disabled"),
	/** Titles and instructions of published assignments. */
	ASSIGNMENTS("assignments", "assignments.translation.enabled", "assignments.translation_disabled");

	private final String featureKey;

	private final String settingKey;

	private final String disabledCode;

	TranslationArea(String featureKey, String settingKey, String disabledCode) {
		this.featureKey = featureKey;
		this.settingKey = settingKey;
		this.disabledCode = disabledCode;
	}

	public String featureKey() {
		return this.featureKey;
	}

	public String settingKey() {
		return this.settingKey;
	}

	public String disabledCode() {
		return this.disabledCode;
	}

}

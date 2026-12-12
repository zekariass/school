package com.nemaz.school.tutoring.application;

import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.stereotype.Component;

/**
 * The settings of individual lessons (definitions with floors and ceilings in {@code R__20_definitions.sql}; docs section 8). Read live
 * on every use; a country's value wins where the definition allows it. Nothing here is a constant: the fallbacks are the definitions'
 * own defaults, used only when a value is null.
 */
@Component
public class LessonSettings {

	private final SettingsService settings;

	LessonSettings(SettingsService settings) {
		this.settings = settings;
	}

	private static SettingScope country(String code) {
		return (code == null) ? SettingScope.platform() : SettingScope.country(code);
	}

	boolean enabled(String countryCode) {
		return this.settings.getBoolean("tutoring.enabled", country(countryCode));
	}

	boolean paymentsEnabled(String countryCode) {
		return this.settings.getBoolean("tutoring.payments_enabled", country(countryCode));
	}

	int holdMinutes() {
		return this.settings.getInt("tutoring.hold_minutes", SettingScope.platform()).orElse(15);
	}

	int cancelFreeHours(String countryCode) {
		return this.settings.getInt("tutoring.cancel_free_hours", country(countryCode)).orElse(24);
	}

	int earningsHoldDays() {
		return this.settings.getInt("tutoring.earnings_hold_days", SettingScope.platform()).orElse(3);
	}

	int settlementWaitHours() {
		return this.settings.getInt("tutoring.settlement_wait_hours", SettingScope.platform()).orElse(26);
	}

	/** The share of the scheduled minutes the tutor must be present for to count as present (1 to 100). */
	int minTutorPresencePct() {
		return this.settings.getInt("tutoring.min_tutor_presence_pct", SettingScope.platform()).orElse(50);
	}

	int holdsPerHour() {
		return this.settings.getInt("tutoring.holds_per_hour", SettingScope.platform()).orElse(10);
	}

	int maxLiveHolds() {
		return this.settings.getInt("tutoring.max_live_holds", SettingScope.platform()).orElse(3);
	}

	/** The rate copied onto a booking when it is paid: 0 while the platform takes no commission in the country. */
	int commissionBps(String countryCode) {
		if (!this.settings.getBoolean("tutoring.commission_enabled", country(countryCode))) {
			return 0;
		}
		return this.settings.getInt("tutoring.commission_bps", country(countryCode)).orElse(0);
	}

	long refundSecondApprovalMinor(String countryCode) {
		return this.settings.getObject("tutoring.refund_second_approval_minor", country(countryCode), Long.class).orElse(0L);
	}

	/** M47: group classes may be offered and joined in the country. */
	boolean groupClassesEnabled(String countryCode) {
		return this.settings.getBoolean("tutoring.group_classes_enabled", country(countryCode));
	}

	int groupMaxLearners() {
		return this.settings.getInt("tutoring.group_max_learners", SettingScope.platform()).orElse(12);
	}

	int groupMaxSessions() {
		return this.settings.getInt("tutoring.group_max_sessions", SettingScope.platform()).orElse(12);
	}

	/** M47d: home tutorials (and so HOME group classes) may be used in the country. */
	boolean homeEnabled(String countryCode) {
		return this.settings.getBoolean("tutoring.home_enabled", country(countryCode));
	}

	/** M47d: hours a request for a place may wait for the tutor's answer (the home tutorials' own setting). */
	int homeRequestExpiryHours() {
		return this.settings.getInt("tutoring.home_request_expiry_hours", SettingScope.platform()).orElse(72);
	}

	/** M50: reviews and ratings may be written and shown in the country (until then no rating is shown anywhere). */
	boolean reviewsEnabled(String countryCode) {
		return this.settings.getBoolean("tutoring.reviews_enabled", country(countryCode));
	}

	int reviewWindowDays() {
		return this.settings.getInt("tutoring.review_window_days", SettingScope.platform()).orElse(30);
	}

	/** The fewest different adults with published reviews a tutor needs before a rating or a review is shown (at least 3: one family is never picked out). */
	int reviewsMinCount() {
		return Math.max(3, this.settings.getInt("tutoring.reviews_min_count", SettingScope.platform()).orElse(3));
	}

	/** The fewest different families with a completed lesson or class (last 90 days) before "recently booked" is shown (at least 3). */
	int recentlyBookedMin() {
		return Math.max(3, this.settings.getInt("tutoring.recently_booked_min", SettingScope.platform()).orElse(5));
	}

	int joinOpensMinutes() {
		return this.settings.getInt("classroom.join_opens_minutes", SettingScope.platform()).orElse(10);
	}

}

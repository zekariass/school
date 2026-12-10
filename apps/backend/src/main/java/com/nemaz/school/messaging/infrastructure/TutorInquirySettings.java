package com.nemaz.school.messaging.infrastructure;

import java.util.Map;

import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.stereotype.Component;

/**
 * The platform settings of the tutor inquiry (Messaging_Rules R14.5, R14.8; {@code tutor_inquiry.*}, platform scope only). Every
 * number is a setting a platform administrator edits (audited) within its range; {@link #FLOORS} is the safety floor that
 * {@code TutorInquirySettingsGuard} enforces on every change, and every read is clamped to it again, so a value that reached the
 * database some other way can never weaken the rule. Read on every use: a change applies at once.
 */
@Component
public class TutorInquirySettings {

	public static final String DAILY_NEW_PER_USER = "tutor_inquiry.daily_new_per_user";

	public static final String LIVE_PER_TUTOR_AND_USER = "tutor_inquiry.live_per_tutor_and_user";

	public static final String WEEKLY_NEW_PEOPLE_PER_TUTOR = "tutor_inquiry.weekly_new_people_per_tutor";

	public static final String FIRST_MESSAGE_MAX_CHARS = "tutor_inquiry.first_message_max_chars";

	public static final String FIRST_MESSAGE_LINKS_ALLOWED = "tutor_inquiry.first_message_links_allowed";

	public static final String STUDENTS_ALLOWED = "tutor_inquiry.students_allowed";

	public static final String AUTO_CLOSE_DAYS = "tutor_inquiry.auto_close_days";

	public static final String FLAG_MINOR_FIRST_REPLIES = "tutor_inquiry.flag.minor_first_replies_per_week";

	public static final String FLAG_CONTACT_NOTICES = "tutor_inquiry.flag.contact_notices_per_week";

	/**
	 * The safety floor of each numeric setting: the most a value may be (a larger value is a weaker rule). The two booleans have the
	 * floor {@code false} (no links in a first message, never a student sender).
	 */
	public static final Map<String, Integer> FLOORS = Map.of(DAILY_NEW_PER_USER, 5, LIVE_PER_TUTOR_AND_USER, 1, WEEKLY_NEW_PEOPLE_PER_TUTOR,
			30, FIRST_MESSAGE_MAX_CHARS, 1000, AUTO_CLOSE_DAYS, 30, FLAG_MINOR_FIRST_REPLIES, 20, FLAG_CONTACT_NOTICES, 5);

	public static final java.util.Set<String> FALSE_FLOORS = java.util.Set.of(FIRST_MESSAGE_LINKS_ALLOWED, STUDENTS_ALLOWED);

	private final SettingsService settings;

	TutorInquirySettings(SettingsService settings) {
		this.settings = settings;
	}

	private int number(String key) {
		int floor = FLOORS.get(key);
		int value = this.settings.getInt(key, SettingScope.platform()).orElse(floor);
		return Math.max(1, Math.min(value, floor));
	}

	public int dailyNewPerUser() {
		return number(DAILY_NEW_PER_USER);
	}

	public int livePerTutorAndUser() {
		return number(LIVE_PER_TUTOR_AND_USER);
	}

	public int weeklyNewPeoplePerTutor() {
		return number(WEEKLY_NEW_PEOPLE_PER_TUTOR);
	}

	public int firstMessageMaxChars() {
		return number(FIRST_MESSAGE_MAX_CHARS);
	}

	/** Always false in this version: the floor refuses true, and a true that bypassed the guard is ignored. */
	public boolean firstMessageLinksAllowed() {
		return false;
	}

	/** Always false: a student never contacts a tutor (owner decision, 26 November 2026). */
	public boolean studentsAllowed() {
		return false;
	}

	public int autoCloseDays() {
		return number(AUTO_CLOSE_DAYS);
	}

	public int flagMinorFirstReplies() {
		return number(FLAG_MINOR_FIRST_REPLIES);
	}

	public int flagContactNotices() {
		return number(FLAG_CONTACT_NOTICES);
	}

}

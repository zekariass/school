package com.nemaz.school.classroom.application;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.nemaz.school.classroom.MediaFormat;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingValue;
import com.nemaz.school.tenancy.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The platform settings the classroom reads (all at platform scope, read live: an administrator's change applies to the next
 * join). The cost rates belong to the tutoring lane (M44): they are read by key, and while a key is not defined (or holds no
 * integer) its rate counts as zero, with one WARN per key and process.
 */
@Component
public class ClassroomSettings {

	public static final String PROVIDER = "classroom.provider";

	public static final String JOIN_OPENS_MINUTES = "classroom.join_opens_minutes";

	public static final String WHITEBOARD_ENABLED = "classroom.whiteboard_enabled";

	public static final String CHAT_PERSIST = "classroom.chat_persist";

	public static final String PRESET_PREFIX = "classroom.presets.";

	/** Defined by the tutoring lane (M44, {@code docs/Tutor_Marketplace.md} section 6.2). */
	public static final String COST_VIDEO = "classroom.cost.video_per_minute_micro_usd";

	/** Defined by the tutoring lane (M44, {@code docs/Tutor_Marketplace.md} section 6.2). */
	public static final String COST_AUDIO = "classroom.cost.audio_per_minute_micro_usd";

	private static final Logger log = LoggerFactory.getLogger(ClassroomSettings.class);

	private final SettingsService settings;

	private final JdbcClient jdbc;

	private final Set<String> warned = ConcurrentHashMap.newKeySet();

	ClassroomSettings(SettingsService settings, JdbcClient jdbc) {
		this.settings = settings;
		this.jdbc = jdbc;
	}

	/** The provider of new rooms ({@code SIMULATED} or {@code REALTIMEKIT}). */
	public String provider() {
		return this.settings.getString(PROVIDER, SettingScope.platform()).orElse("");
	}

	public Duration joinOpens() {
		return Duration.ofMinutes(this.settings.getInt(JOIN_OPENS_MINUTES, SettingScope.platform()).orElse(10));
	}

	/** The preset key of a role in a format ({@code classroom.presets.learner_video}; one preset for every observer). */
	public static String presetKey(SeatRole role, MediaFormat format) {
		String suffix = (format == MediaFormat.AUDIO) ? "_audio" : "_video";
		return PRESET_PREFIX + switch (role) {
			case HOST -> "host" + suffix;
			case LEARNER -> "learner" + suffix;
			case OBSERVER -> "observer";
		};
	}

	/**
	 * The preset key of a role in a format in a <b>host-centred</b> room (M47 group sessions): the learners and observers of such a room
	 * see and hear only the host (no participant list, no chat, polls, files or plugins, the other participants' names hidden), so their
	 * presets are their own ({@code classroom.presets.group_learner_video|group_learner_audio|group_observer}); the host's is the usual one.
	 */
	public static String presetKey(SeatRole role, MediaFormat format, boolean hostCentred) {
		if (!hostCentred || role == SeatRole.HOST) {
			return presetKey(role, format);
		}
		String suffix = (format == MediaFormat.AUDIO) ? "_audio" : "_video";
		return PRESET_PREFIX + ((role == SeatRole.LEARNER) ? "group_learner" + suffix : "group_observer");
	}

	/** Every preset key. */
	public static List<String> presetKeys() {
		return List.of(PRESET_PREFIX + "host_video", PRESET_PREFIX + "host_audio", PRESET_PREFIX + "learner_video",
				PRESET_PREFIX + "learner_audio", PRESET_PREFIX + "observer", PRESET_PREFIX + "group_learner_video",
				PRESET_PREFIX + "group_learner_audio", PRESET_PREFIX + "group_observer");
	}

	/** The preset name of a role in a format; empty when the operator has not named it. */
	public String preset(SeatRole role, MediaFormat format) {
		return preset(role, format, false);
	}

	/** The preset name of a role in a format, in a host-centred room or not; empty when the operator has not named it. */
	public String preset(SeatRole role, MediaFormat format, boolean hostCentred) {
		return this.settings.getString(presetKey(role, format, hostCentred), SettingScope.platform()).orElse("").trim();
	}

	/** The preset keys that are still blank. */
	public List<String> missingPresets() {
		return presetKeys().stream()
			.filter((key) -> this.settings.getString(key, SettingScope.platform()).orElse("").isBlank())
			.toList();
	}

	/**
	 * The provider's price per participant-minute of a format, in micro-USD (zero while the tutoring lane's setting is not
	 * defined). Safe inside a transaction: an undefined key is never resolved (that would throw and mark the transaction).
	 */
	public long costPerMinuteMicroUsd(MediaFormat format) {
		String key = (format == MediaFormat.AUDIO) ? COST_AUDIO : COST_VIDEO;
		Boolean defined = this.jdbc.sql("select exists (select 1 from setting_definitions where key = :key)")
			.param("key", key)
			.query(Boolean.class)
			.single();
		if (!Boolean.TRUE.equals(defined)) {
			warnOnce(key, "is not defined yet");
			return 0;
		}
		SettingValue value = this.settings.resolve(key, SettingScope.platform());
		JsonNode node = value.value();
		if (node == null || !node.isIntegralNumber() || node.asLong() < 0) {
			warnOnce(key, "holds no non-negative integer");
			return 0;
		}
		return node.asLong();
	}

	private void warnOnce(String key, String what) {
		if (this.warned.add(key + what)) {
			log.warn("Classroom cost setting {} {}: estimated provider costs count it as zero", key, what);
		}
	}

}

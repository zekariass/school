package com.nemaz.school.classroom.application;

import java.util.List;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.tenancy.SettingChangeGuard;
import tools.jackson.databind.JsonNode;

import org.springframework.stereotype.Component;

/**
 * The rules of the classroom settings that a schema cannot say (409, whoever asks):
 * <ul>
 * <li>{@code classroom.whiteboard_enabled} and {@code classroom.chat_persist} cannot be switched on in this release (D62: the
 * provider keeps boards indefinitely and cannot delete them; no notice to families exists yet; persisted chat is not configured
 * by the platform) ({@code classroom.setting_unavailable});</li>
 * <li>{@code classroom.provider} becomes {@code REALTIMEKIT} only when its adapter is configured on this instance
 * ({@code classroom.provider_not_configured}) and every preset is named ({@code classroom.presets_missing});</li>
 * <li>a preset cannot be blanked while {@code REALTIMEKIT} is chosen ({@code classroom.presets_missing});</li>
 * <li><b>interim guard against a swapped preset in a group room</b> ({@code classroom.preset_name_invalid}): the clients cannot yet tell
 * the host's preset from a learner's by anything but the name, so a {@code group_learner_*} value must contain "learner", the
 * {@code group_observer} value "observer", and a {@code host_*} value neither word (Runbook 19.1 asks for names that say what they are).</li>
 * </ul>
 */
@Component
class ClassroomSettingsGuard implements SettingChangeGuard {

	private final VideoRoomProviders providers;

	private final ClassroomSettings settings;

	ClassroomSettingsGuard(VideoRoomProviders providers, ClassroomSettings settings) {
		this.providers = providers;
		this.settings = settings;
	}

	@Override
	public void check(Change change) {
		String key = change.key();
		if (!key.startsWith("classroom.")) {
			return;
		}
		JsonNode after = change.effectiveAfter();
		if ((ClassroomSettings.WHITEBOARD_ENABLED.equals(key) || ClassroomSettings.CHAT_PERSIST.equals(key)) && after != null
				&& after.isBoolean() && after.asBoolean()) {
			throw ApiException.conflict("classroom.setting_unavailable");
		}
		if (ClassroomSettings.PROVIDER.equals(key) && after != null && after.isString()) {
			String provider = after.asString();
			if (!"REALTIMEKIT".equals(provider)) {
				return;
			}
			if (!this.providers.configured(provider)) {
				throw ApiException.conflict("classroom.provider_not_configured");
			}
			if (!this.settings.missingPresets().isEmpty()) {
				throw ApiException.conflict("classroom.presets_missing");
			}
		}
		if (after != null && after.isString() && !after.asString().isBlank() && !presetNameFits(key, after.asString())) {
			throw ApiException.conflict("classroom.preset_name_invalid");
		}
		List<String> presets = ClassroomSettings.presetKeys();
		if (presets.contains(key) && "REALTIMEKIT".equals(this.settings.provider())
				&& (after == null || !after.isString() || after.asString().isBlank())) {
			throw ApiException.conflict("classroom.presets_missing");
		}
	}

	/** The naming rule of the group presets: a name says what the preset is, so a swap of two cannot be set (case does not matter). */
	static boolean presetNameFits(String key, String name) {
		String value = name.toLowerCase(java.util.Locale.ROOT);
		String prefix = ClassroomSettings.PRESET_PREFIX;
		if (key.startsWith(prefix + "group_learner_")) {
			return value.contains("learner");
		}
		if (key.equals(prefix + "group_observer")) {
			return value.contains("observer");
		}
		if (key.startsWith(prefix + "host_")) {
			return !value.contains("learner") && !value.contains("observer");
		}
		return true;
	}

}

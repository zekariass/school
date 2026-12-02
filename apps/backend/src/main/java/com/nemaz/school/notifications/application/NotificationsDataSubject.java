package com.nemaz.school.notifications.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The notifications module's data-subject hook (M21a). <b>Export:</b> the person's inbox (type, title and body as they were
 * rendered for them, read and archived times), their preferences and quiet hours, and their registered devices (platform,
 * provider, app version, model, times; never the push token, which is a credential). <b>Erasure:</b> the inbox with its delivery
 * rows (destinations included), the devices, the preferences and the settings go; inbox rows of a held school stay.
 */
@Component
class NotificationsDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	NotificationsDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "notifications";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		List<Map<String, Object>> inbox = this.jdbc.sql("""
				select type_code, title, body, priority, created_at, read_at, archived_at from notifications
				where user_id = :id order by created_at desc limit 1000""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("type", rs.getString("type_code"));
				row.put("title", rs.getString("title"));
				if (rs.getString("body") != null) {
					row.put("body", rs.getString("body"));
				}
				row.put("priority", rs.getString("priority"));
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				if (rs.getTimestamp("read_at") != null) {
					row.put("readAt", rs.getTimestamp("read_at").toInstant().toString());
				}
				if (rs.getTimestamp("archived_at") != null) {
					row.put("archivedAt", rs.getTimestamp("archived_at").toInstant().toString());
				}
				return row;
			})
			.list();
		List<Map<String, Object>> preferences = this.jdbc.sql("""
				select type_code, channel, enabled from notification_preferences where user_id = :id order by type_code, channel""")
			.param("id", id)
			.query((rs, i) -> Map.<String, Object>of("type", rs.getString(1), "channel", rs.getString(2), "enabled", rs.getBoolean(3)))
			.list();
		Map<String, Object> settings = this.jdbc.sql("""
				select quiet_hours_start, quiet_hours_end, digest_mode from user_notification_settings where user_id = :id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				if (rs.getTime("quiet_hours_start") != null) {
					row.put("quietHoursStart", rs.getTime("quiet_hours_start").toLocalTime().toString());
					row.put("quietHoursEnd", rs.getTime("quiet_hours_end").toLocalTime().toString());
				}
				row.put("digestMode", rs.getString("digest_mode"));
				return row;
			})
			.optional()
			.orElse(Map.of());
		List<Map<String, Object>> devices = this.jdbc.sql("""
				select platform, provider, app_version, device_model, locale, created_at, last_seen_at, revoked_at from push_devices
				where user_id = :id order by created_at""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("platform", rs.getString("platform"));
				row.put("provider", rs.getString("provider"));
				putIf(row, "appVersion", rs.getString("app_version"));
				putIf(row, "deviceModel", rs.getString("device_model"));
				putIf(row, "locale", rs.getString("locale"));
				row.put("registeredAt", rs.getTimestamp("created_at").toInstant().toString());
				if (rs.getTimestamp("last_seen_at") != null) {
					row.put("lastSeenAt", rs.getTimestamp("last_seen_at").toInstant().toString());
				}
				if (rs.getTimestamp("revoked_at") != null) {
					row.put("removedAt", rs.getTimestamp("revoked_at").toInstant().toString());
				}
				return row;
			})
			.list();
		if (inbox.isEmpty() && preferences.isEmpty() && settings.isEmpty() && devices.isEmpty()) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("inbox", inbox);
		data.put("preferences", preferences);
		data.put("settings", settings);
		data.put("devices", devices);
		return new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		int inbox = this.jdbc.sql("""
				delete from notifications where user_id = :id and (school_id is null or not (school_id = any(:held)))""")
			.param("id", id)
			.param("held", held)
			.update();
		boolean kept = this.jdbc.sql("select exists (select 1 from notifications where user_id = :id)")
			.param("id", id)
			.query(Boolean.class)
			.single();
		int devices = 0;
		if (!kept) {
			// a delivery of a kept inbox row may name a device: devices go only with the whole inbox
			devices = this.jdbc.sql("delete from push_devices where user_id = :id").param("id", id).update();
		}
		int preferences = this.jdbc.sql("delete from notification_preferences where user_id = :id").param("id", id).update();
		int settings = this.jdbc.sql("delete from user_notification_settings where user_id = :id").param("id", id).update();
		return kept ? ErasureResult.partlyRetained(java.util.Set.of(com.nemaz.school.governance.RetainedReason.LEGAL_HOLD))
				: ErasureResult.of(inbox + devices + preferences + settings > 0, java.util.Set.of());
	}

	private static void putIf(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, value);
		}
	}

}

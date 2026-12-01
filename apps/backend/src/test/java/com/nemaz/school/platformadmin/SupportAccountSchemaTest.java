package com.nemaz.school.platformadmin;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;

import com.nemaz.school.platformadmin.application.SupportModels.SupportAccountView;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The support view is an ALLOWLIST (docs/Safeguarding_Rules.md S7.4): this walks every record component reachable from
 * {@link SupportAccountView} and fails when a field appears that is not listed here. Adding one is a deliberate act: check that
 * it is not content (messages, posts, portfolio, announcements, incidents, cases), not a child's data other than the account's
 * own, and not a secret (tokens, addresses, user agents, notes, reasons), then add it below.
 */
class SupportAccountSchemaTest {

	private static final Set<String> ALLOWED = Set.of(
			"SupportAccountView.session", "SupportAccountView.account", "SupportAccountView.memberships",
			"SupportAccountView.otherRoles", "SupportAccountView.devices", "SupportAccountView.recentActivity",
			"SupportAccountView.notificationDeliveries", "SupportAccountView.lock",
			"SupportSessionWindow.id", "SupportSessionWindow.expiresAt",
			"SupportAccount.id", "SupportAccount.displayName", "SupportAccount.status", "SupportAccount.accountType",
			"SupportAccount.createdAt", "SupportAccount.lastSignInAt", "SupportAccount.maskedPhone", "SupportAccount.maskedEmail",
			"SupportAccount.preferredLanguage", "SupportAccount.homeCountry",
			"SupportSchoolMembership.schoolId", "SupportSchoolMembership.schoolName", "SupportSchoolMembership.roleCodes",
			"SupportSchoolMembership.staff", "SupportSchoolMembership.student", "SupportSchoolMembership.guardian",
			"SupportStaffMembership.staffType", "SupportStaffMembership.status",
			"SupportStudentMembership.status",
			"SupportGuardianMembership.linkedChildren", "SupportGuardianMembership.links",
			"SupportLinkCount.status", "SupportLinkCount.count",
			"SupportOtherRole.roleCode", "SupportOtherRole.scopeLevel",
			"SupportDevice.sessionActive", "SupportDevice.startedAt", "SupportDevice.lastSeenAt", "SupportDevice.sessionExpiresAt",
			"SupportDevice.signInMethod", "SupportDevice.platform", "SupportDevice.appVersion", "SupportDevice.pushRegistered",
			"SupportAuditEvent.occurredAt", "SupportAuditEvent.action", "SupportAuditEvent.outcome", "SupportAuditEvent.schoolId",
			"SupportAuditEvent.relation",
			"SupportDelivery.notificationType", "SupportDelivery.channel", "SupportDelivery.status", "SupportDelivery.createdAt",
			"SupportDelivery.sentAt", "SupportDelivery.failureCode",
			"SupportLockState.locked", "SupportLockState.latestAction", "SupportLockState.latestReasonCode",
			"SupportLockState.latestActionAt");

	/** Words that must never name a field of the support view, whatever the allowlist says. */
	private static final Set<String> FORBIDDEN_WORDS = Set.of("token", "ip", "address", "agent", "useragent", "title", "body",
			"data", "text", "note", "reason", "message", "content", "narrative", "birth", "gender", "username", "password", "secret",
			"hash", "child", "metadata", "changes", "destination", "error", "caption", "comment");

	@Test
	void theSupportViewHasExactlyTheAllowedFields() {
		Set<String> fields = new TreeSet<>();
		walk(SupportAccountView.class, fields, new TreeSet<>());
		assertThat(fields).containsExactlyInAnyOrderElementsOf(ALLOWED);
	}

	@Test
	void noFieldOfTheSupportViewIsNamedLikeContentOrASecret() {
		Set<String> fields = new TreeSet<>();
		walk(SupportAccountView.class, fields, new TreeSet<>());
		for (String field : fields) {
			String name = field.substring(field.indexOf('.') + 1);
			java.util.List<String> words = splitCamel(name);
			if (words.getLast().equals("code") || words.getLast().equals("codes")) {
				// a code from a fixed list (latestReasonCode, roleCodes, failureCode), never free text
				words = words.subList(0, words.size() - 1).stream().filter((w) -> !w.equals("reason")).toList();
			}
			for (String word : words) {
				assertThat(FORBIDDEN_WORDS).as(field).doesNotContain(word);
			}
		}
	}

	private static void walk(Class<?> type, Set<String> fields, Set<String> seen) {
		if (!type.isRecord() || !seen.add(type.getName())) {
			return;
		}
		for (RecordComponent component : type.getRecordComponents()) {
			fields.add(type.getSimpleName() + "." + component.getName());
			walkType(component.getGenericType(), fields, seen);
		}
	}

	private static void walkType(Type type, Set<String> fields, Set<String> seen) {
		if (type instanceof Class<?> c) {
			walk(c, fields, seen);
		}
		else if (type instanceof ParameterizedType p) {
			if (p.getRawType() instanceof Class<?> raw && Collection.class.isAssignableFrom(raw)) {
				for (Type argument : p.getActualTypeArguments()) {
					walkType(argument, fields, seen);
				}
			}
			else {
				throw new AssertionError("Unexpected generic type in the support view: " + p);
			}
		}
	}

	private static java.util.List<String> splitCamel(String name) {
		return java.util.Arrays.stream(name.split("(?<=[a-z])(?=[A-Z])")).map((w) -> w.toLowerCase(java.util.Locale.ROOT)).toList();
	}

}

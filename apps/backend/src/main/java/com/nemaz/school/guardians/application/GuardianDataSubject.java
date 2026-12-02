package com.nemaz.school.guardians.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.governance.SchoolRecordHolders;
import com.nemaz.school.governance.SubjectRepresentatives;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianPermission;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The guardians module's part of data governance (M21a).
 * <ul>
 * <li><b>Who may act for a child</b> ({@link SubjectRepresentatives}): exactly {@code GuardianAccess.can(adult, child,
 * GIVE_CONSENT)}: an ACTIVE link, not custody-restricted, whose consent flag is on. Pending, rejected, revoked and restricted
 * links count for nothing.</li>
 * <li><b>School records</b> ({@link SchoolRecordHolders}): the schools that verified one of the person's links (as guardian or
 * as child).</li>
 * <li><b>Export</b> (the person as a guardian): their own links (relationship, primary, status, how it was requested, when it
 * was verified, the permission flags), without the child's id, without any note and without any custody information, and their
 * contact preference. A child's export holds nothing from here: the links name other adults.</li>
 * <li><b>Erasure:</b> the person's links (as guardian or as child) are revoked and lose their decision and restriction notes;
 * invitations they accepted or that were about them lose their destination, typed name and payload (live ones are revoked);
 * the contact preference goes. <b>A custody-restricted link is never changed</b> (SAFEGUARDING_RECORD): the school must keep
 * knowing that this adult may not see this child. Consent decisions refer to links, so links are kept as rows.</li>
 * </ul>
 */
@Component
class GuardianDataSubject implements PersonalDataHook, SubjectRepresentatives, SchoolRecordHolders {

	private final JdbcClient jdbc;

	private final GuardianAccess access;

	private final Clock clock;

	GuardianDataSubject(JdbcClient jdbc, GuardianAccess access, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "guardians";
	}

	@Override
	public boolean mayActFor(UUID requesterUserId, UUID subjectUserId) {
		return this.access.can(requesterUserId, subjectUserId, GuardianPermission.GIVE_CONSENT);
	}

	@Override
	public Set<UUID> schoolsHoldingRecordsOf(UUID userId) {
		return new HashSet<>(this.jdbc.sql("""
				select distinct verified_by_school_id from student_guardians
				where (guardian_id = :id or student_id = :id) and verified_by_school_id is not null""")
			.param("id", userId)
			.query(UUID.class)
			.list());
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		List<Map<String, Object>> links = this.jdbc.sql("""
				select id, relationship_type, is_primary, status, requested_via, verified_at, can_view_academics, can_message_staff,
				       can_receive_notifications, can_award_points, can_give_consent, can_book_and_pay, created_at, revoked_at
				from student_guardians where guardian_id = :id order by created_at""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("linkId", rs.getObject("id").toString());
				row.put("relationship", rs.getString("relationship_type"));
				row.put("primary", rs.getBoolean("is_primary"));
				row.put("status", rs.getString("status"));
				row.put("requestedVia", rs.getString("requested_via"));
				if (rs.getTimestamp("verified_at") != null) {
					row.put("verifiedAt", rs.getTimestamp("verified_at").toInstant().toString());
				}
				Map<String, Object> permissions = new LinkedHashMap<>();
				permissions.put("viewAcademics", rs.getBoolean("can_view_academics"));
				permissions.put("messageStaff", rs.getBoolean("can_message_staff"));
				permissions.put("receiveNotifications", rs.getBoolean("can_receive_notifications"));
				permissions.put("awardPoints", rs.getBoolean("can_award_points"));
				permissions.put("giveConsent", rs.getBoolean("can_give_consent"));
				permissions.put("bookAndPay", rs.getBoolean("can_book_and_pay"));
				row.put("permissions", permissions);
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				if (rs.getTimestamp("revoked_at") != null) {
					row.put("revokedAt", rs.getTimestamp("revoked_at").toInstant().toString());
				}
				return row;
			})
			.list();
		String channel = this.jdbc.sql("select preferred_contact_channel from guardian_profiles where user_id = :id")
			.param("id", id)
			.query(String.class)
			.optional()
			.orElse(null);
		if (links.isEmpty() && channel == null) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("links", links);
		if (channel != null) {
			data.put("preferredContactChannel", channel);
		}
		return new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		Timestamp now = Timestamp.from(this.clock.instant());
		int links = this.jdbc.sql("""
				update student_guardians set
				  status = case when status in ('PENDING', 'ACTIVE') then 'REVOKED' else status end,
				  revoked_at = case when status in ('PENDING', 'ACTIVE') then :now else revoked_at end,
				  revoked_by = case when status in ('PENDING', 'ACTIVE') then :actor else revoked_by end,
				  is_primary = false, decision_note = null, restriction_note = null, updated_at = :now, version = version + 1
				where (guardian_id = :id or student_id = :id) and not custody_restricted
				  and (verified_by_school_id is null or not (verified_by_school_id = any(:held)))
				  and (status in ('PENDING', 'ACTIVE') or is_primary or decision_note is not null or restriction_note is not null)""")
			.param("now", now)
			.param("actor", context.requestedBy())
			.param("id", id)
			.param("held", held)
			.update();
		Boolean restricted = this.jdbc.sql("""
				select exists (select 1 from student_guardians where (guardian_id = :id or student_id = :id) and custody_restricted)""")
			.param("id", id)
			.query(Boolean.class)
			.single();
		if (Boolean.TRUE.equals(restricted)) {
			kept.add(RetainedReason.SAFEGUARDING_RECORD);
		}
		Boolean legal = this.jdbc.sql("""
				select exists (select 1 from student_guardians where (guardian_id = :id or student_id = :id)
				  and verified_by_school_id = any(:held))""")
			.param("id", id)
			.param("held", held)
			.query(Boolean.class)
			.single();
		if (Boolean.TRUE.equals(legal)) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		int invitations = this.jdbc.sql("""
				update invitations set destination_e164 = null, destination_email = null, guardian_name = null, payload = null,
				  status = case when status in ('PENDING', 'SENT') then 'REVOKED' else status end,
				  revoked_at = case when status in ('PENDING', 'SENT') then :now else revoked_at end,
				  revoked_by = case when status in ('PENDING', 'SENT') then :actor else revoked_by end
				where (accepted_by = :id or student_id = :id)
				  and (school_id is null or not (school_id = any(:held)))
				  and (destination_e164 is not null or destination_email is not null or guardian_name is not null or payload is not null
				       or status in ('PENDING', 'SENT'))""")
			.param("now", now)
			.param("actor", context.requestedBy())
			.param("id", id)
			.param("held", held)
			.update();
		int profile = this.jdbc.sql("""
				update guardian_profiles set preferred_contact_channel = null where user_id = :id and preferred_contact_channel is not null""")
			.param("id", id)
			.update();
		return ErasureResult.of(links + invitations + profile > 0, kept);
	}

}

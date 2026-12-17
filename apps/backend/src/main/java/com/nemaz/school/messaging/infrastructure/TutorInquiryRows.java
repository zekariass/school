package com.nemaz.school.messaging.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;

/** The row of {@code tutor_inquiries} (alias {@code ti}) as the tutor inquiry services read it (Messaging_Rules R14). */
public final class TutorInquiryRows {

	public static final String COLUMNS = """
			ti.id as ti_id, ti.tutor_id as ti_tutor, ti.inquirer_id as ti_inquirer, ti.inquirer_role as ti_role,
			ti.learner_age_band as ti_band, ti.subject_name as ti_subject, ti.conversation_id as ti_conv, ti.status as ti_status,
			ti.closed_reason as ti_closed_reason, ti.closed_by as ti_closed_by, ti.family_notice_version_id as ti_notice,
			ti.contact_notice_count as ti_notices, ti.first_replied_at as ti_replied, ti.closed_at as ti_closed,
			ti.created_at as ti_created""";

	private TutorInquiryRows() {
	}

	public record InquiryRow(UUID id, UUID tutorId, UUID inquirerId, String inquirerRole, String ageBand, String subjectName,
			UUID conversationId, String status, String closedReason, UUID closedBy, UUID noticeVersionId, int contactNoticeCount,
			Instant firstRepliedAt, Instant closedAt, Instant createdAt) {

		/** OPEN or REPLIED: both sides may still write. */
		public boolean live() {
			return "OPEN".equals(this.status) || "REPLIED".equals(this.status);
		}

		/** The other person of the inquiry. */
		public UUID otherOf(UUID userId) {
			return userId.equals(this.tutorId) ? this.inquirerId : this.tutorId;
		}

		/** A child is concerned: a parent asking for a learner who is not an adult. */
		public boolean aboutAChild() {
			return "PARENT".equals(this.inquirerRole) && !"ADULT".equals(this.ageBand);
		}

		@Override
		public String toString() {
			return "InquiryRow[" + this.id + ", " + this.status + "]";
		}

	}

	public static InquiryRow inquiry(ResultSet rs) throws SQLException {
		return new InquiryRow(Rows.uuid(rs, "ti_id"), Rows.uuid(rs, "ti_tutor"), Rows.uuid(rs, "ti_inquirer"), rs.getString("ti_role"),
				rs.getString("ti_band"), rs.getString("ti_subject"), Rows.uuid(rs, "ti_conv"), rs.getString("ti_status"),
				rs.getString("ti_closed_reason"), Rows.uuid(rs, "ti_closed_by"), Rows.uuid(rs, "ti_notice"), rs.getInt("ti_notices"),
				Rows.instant(rs, "ti_replied"), Rows.instant(rs, "ti_closed"), Rows.instant(rs, "ti_created"));
	}

}

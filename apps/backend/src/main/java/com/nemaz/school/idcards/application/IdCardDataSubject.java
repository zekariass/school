package com.nemaz.school.idcards.application;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.attendance.AttendanceCredentials;
import com.nemaz.school.attendance.AttendanceCredentials.Reason;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.media.MediaService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The ID cards module's data-subject hook (M21a checklist).
 * <p>
 * <b>Export</b>, the person's own cards only (as a student, or as a staff member): the card number, the kind, the state and the
 * dates, the reason a card ended, and the id of their own photo. Never the QR or any credential, never the template of another
 * person, never who else holds a card.
 * <p>
 * <b>Erasure:</b> every card of the person is ended (its credential revoked, so a kept card is refused at the scanner), its photo
 * discarded and the card row removed. A card of a school under a legal hold is left alone ({@code LEGAL_HOLD}).
 */
@Component
class IdCardDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final AttendanceCredentials credentials;

	private final MediaService media;

	IdCardDataSubject(JdbcClient jdbc, AttendanceCredentials credentials, MediaService media) {
		this.jdbc = jdbc;
		this.credentials = credentials;
		this.media = media;
	}

	@Override
	public String module() {
		return "idcards";
	}

	private static final String OWN = """
			from id_cards c left join school_staff st on st.id = c.staff_id
			where c.student_id = :u or st.user_id = :u""";

	@Override
	public ExportSection export(DataSubject subject) {
		List<Map<String, Object>> cards = this.jdbc.sql("""
				select c.id, c.school_id, c.subject_type, c.card_no, c.status, c.issued_at, c.valid_until, c.revoked_at, c.revoked_reason,
				       c.photo_media_id\n""" + OWN + " order by c.issued_at, c.id")
			.param("u", subject.userId())
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("kind", rs.getString("subject_type"));
				row.put("cardNumber", rs.getString("card_no"));
				row.put("status", rs.getString("status"));
				row.put("issuedAt", rs.getTimestamp("issued_at").toInstant().toString());
				if (rs.getDate("valid_until") != null) {
					row.put("validUntil", rs.getDate("valid_until").toLocalDate().toString());
				}
				if (rs.getTimestamp("revoked_at") != null) {
					row.put("endedAt", rs.getTimestamp("revoked_at").toInstant().toString());
					row.put("endedReason", rs.getString("revoked_reason"));
				}
				if (rs.getObject("photo_media_id") != null) {
					row.put("photoFileId", rs.getObject("photo_media_id").toString());
				}
				return row;
			})
			.list();
		return cards.isEmpty() ? ExportSection.empty(module()) : new ExportSection(module(), Map.of("cards", cards));
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean any = false;
		record Card(UUID id, UUID schoolId, UUID credentialId, UUID photoMediaId) {
		}
		List<Card> cards = this.jdbc.sql("select c.id, c.school_id, c.credential_id, c.photo_media_id " + OWN + " order by c.id for update of c")
			.param("u", context.subjectUserId())
			.query((rs, i) -> new Card(rs.getObject("id", UUID.class), rs.getObject("school_id", UUID.class),
					rs.getObject("credential_id", UUID.class), rs.getObject("photo_media_id", UUID.class)))
			.list();
		for (Card card : cards) {
			if (context.schoolHeld(card.schoolId())) {
				kept.add(RetainedReason.LEGAL_HOLD);
				continue;
			}
			any = true;
			if (card.credentialId() != null) {
				this.credentials.revoke(card.schoolId(), card.credentialId(), Reason.OTHER, context.requestedBy());
			}
			this.jdbc.sql("delete from id_cards where id = :id").param("id", card.id()).update();
			if (card.photoMediaId() != null
					&& !this.jdbc.sql("select exists (select 1 from id_cards where photo_media_id = :m)")
						.param("m", card.photoMediaId())
						.query(Boolean.class)
						.single()) {
				this.media.discard(card.photoMediaId());
			}
		}
		return (!any && !kept.isEmpty()) ? ErasureResult.retained(kept) : ErasureResult.of(any, kept);
	}

}

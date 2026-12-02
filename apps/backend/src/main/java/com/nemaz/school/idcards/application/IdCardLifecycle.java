package com.nemaz.school.idcards.application;

import com.nemaz.school.idcards.application.IdCardModels.CardReason;
import com.nemaz.school.media.MediaDeleted;
import com.nemaz.school.people.StaffDeactivated;
import com.nemaz.school.people.StudentDeparture;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * A card dies with the person's place in the school (M35, D39):
 * <ul>
 * <li>a student who is withdrawn or marked transferred ({@link StudentDeparture}, called by {@code people} <b>in the same
 * transaction</b> as the status change): the live card and its credential are revoked, so a kept card is refused at its next scan;</li>
 * <li>a staff member who leaves ({@link StaffDeactivated}, after the commit; idempotent: it revokes what is live);</li>
 * <li>a photo that was deleted ({@link MediaDeleted}): the card forgets it.</li>
 * </ul>
 */
@Component
class IdCardLifecycle implements StudentDeparture {

	private final IdCardService cards;

	private final JdbcClient jdbc;

	IdCardLifecycle(IdCardService cards, JdbcClient jdbc) {
		this.cards = cards;
		this.jdbc = jdbc;
	}

	@Override
	public void studentLeft(Departure departure) {
		CardReason reason = (departure.reason() == Reason.TRANSFERRED) ? CardReason.TRANSFERRED : CardReason.LEFT_SCHOOL;
		this.cards.revokeStudentCards(departure.schoolId(), departure.studentId(), reason, departure.actorId());
	}

	@ApplicationModuleListener
	void on(StaffDeactivated event) {
		this.cards.revokeStaffCards(event.schoolId(), event.staffId(), CardReason.LEFT_SCHOOL, event.actorId());
	}

	@ApplicationModuleListener
	void on(MediaDeleted event) {
		this.jdbc.sql("update id_cards set photo_media_id = null where photo_media_id = :m").param("m", event.mediaId()).update();
	}

}

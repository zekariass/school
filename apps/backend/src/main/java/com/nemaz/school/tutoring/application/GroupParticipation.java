package com.nemaz.school.tutoring.application;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;
import com.nemaz.school.tutoring.application.GroupModels.SessionStatus;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.GroupClass;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a person is to a group session, read live (the join endpoint and the classroom policy ask the same question): its tutor, or the
 * booking adult of enrolments that paid for it, with the first names of their learners who may still take part (usable by the adult and,
 * for a child, the minors rule). Nothing when the session is not scheduled or its weekly time does not run (MIN_REACHED, FULL or RUNNING).
 */
@Component
class GroupParticipation {

	private final GroupStore store;

	private final GroupBasis basis;

	GroupParticipation(GroupStore store, GroupBasis basis) {
		this.store = store;
		this.basis = basis;
	}

	record Participation(Section section, Session session, boolean tutor, boolean tutorMayHost, List<String> learnerNames) {

		@Override
		public String toString() {
			return "Participation[section=" + this.section.id() + ", session=" + this.session.id() + ", tutor=" + this.tutor + ", learnerNames=redacted]";
		}

	}

	@Transactional(readOnly = true)
	public Participation of(UUID userId, UUID sessionId) {
		Session session = this.store.findSession(sessionId, false).orElse(null);
		if (session == null || session.status() != SessionStatus.SCHEDULED) {
			return null;
		}
		Section s = this.store.findSection(session.sectionId(), false).orElse(null);
		if (s == null || !(s.status() == SectionStatus.MIN_REACHED || s.status() == SectionStatus.FULL || s.status() == SectionStatus.RUNNING)) {
			return null;
		}
		GroupClass c = this.store.findClass(s.classId(), false).orElseThrow();
		List<Enrolment> paying = this.store.enrolmentsOf(s.id(), EnrolmentStatus.CONFIRMED, EnrolmentStatus.CANCELLED)
			.stream()
			.filter((e) -> e.pays(session.seq()))
			.toList();
		if (userId.equals(s.tutorId())) {
			return new Participation(s, session, true, this.basis.tutorMayHost(c, paying), List.of());
		}
		List<Enrolment> mine = paying.stream().filter((e) -> userId.equals(e.bookedBy())).toList();
		if (mine.isEmpty()) {
			return null;
		}
		List<String> names = new ArrayList<>();
		for (Enrolment e : mine) {
			this.basis.learner(e).filter((l) -> this.basis.minorsRule(c, l)).ifPresent((l) -> names.add(l.firstName()));
		}
		return new Participation(s, session, false, false, names);
	}

}

package com.nemaz.school.governance.application;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.SchoolRecordHolders;
import com.nemaz.school.governance.SubjectRepresentatives;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The union of the modules' answers: which schools hold records of a person, and who may act for whom (deny by default). */
@Component
class SchoolRecords {

	private final ObjectProvider<SchoolRecordHolders> holders;

	private final ObjectProvider<SubjectRepresentatives> representatives;

	SchoolRecords(ObjectProvider<SchoolRecordHolders> holders, ObjectProvider<SubjectRepresentatives> representatives) {
		this.holders = holders;
		this.representatives = representatives;
	}

	Set<UUID> of(UUID userId) {
		Set<UUID> schools = new HashSet<>();
		this.holders.orderedStream().forEach((h) -> schools.addAll(h.schoolsHoldingRecordsOf(userId)));
		schools.remove(null);
		return schools;
	}

	boolean mayActFor(UUID requester, UUID subject) {
		return !requester.equals(subject) && this.representatives.orderedStream().anyMatch((r) -> r.mayActFor(requester, subject));
	}

}

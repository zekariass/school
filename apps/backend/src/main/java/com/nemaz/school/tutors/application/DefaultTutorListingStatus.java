package com.nemaz.school.tutors.application;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.tutors.TutorListingStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link TutorListingStatus}: the directory's own SQL ({@link TutorDirectoryAccess#VISIBLE}) plus the switch of the tutor's country,
 * so the answer is exactly "would a verified adult of that country find this tutor right now".
 */
@Component
class DefaultTutorListingStatus implements TutorListingStatus {

	private final JdbcClient jdbc;

	private final TutorDirectoryAccess access;

	private final TutorAccess tutors;

	DefaultTutorListingStatus(JdbcClient jdbc, TutorDirectoryAccess access, TutorAccess tutors) {
		this.jdbc = jdbc;
		this.access = access;
		this.tutors = tutors;
	}

	@Override
	@Transactional(readOnly = true)
	public boolean isContactable(UUID tutorId) {
		return (tutorId != null) && !contactable(Set.of(tutorId)).isEmpty();
	}

	@Override
	@Transactional(readOnly = true)
	public Set<UUID> contactable(Collection<UUID> tutorIds) {
		if (tutorIds == null || tutorIds.isEmpty()) {
			return Set.of();
		}
		record Row(UUID id, String country) {
		}
		Set<UUID> found = new HashSet<>();
		for (Row row : this.jdbc.sql("""
				select p.user_id, p.country_code from tutor_profiles p join users u on u.id = p.user_id
				 where p.user_id in (:ids) and\s""" + TutorDirectoryAccess.VISIBLE)
			.param("ids", tutorIds)
			.param("listingNow", this.access.now())
			.query((rs, i) -> new Row(rs.getObject("user_id", UUID.class), rs.getString("country_code").trim()))
			.list()) {
			if (this.tutors.enabled(row.country())) {
				found.add(row.id());
			}
		}
		return Set.copyOf(found);
	}

}

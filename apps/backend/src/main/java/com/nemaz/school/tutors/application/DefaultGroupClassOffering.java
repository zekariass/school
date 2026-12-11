package com.nemaz.school.tutors.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tutors.GroupClassOffering;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceMedia;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link GroupClassOffering} for the group classes of the booking module (M47): the profile's country and zone, the session lengths of the
 * country, the tutor's own subjects, the price floor with the class's least number of learners (the same rule and refusals as a service's
 * price, {@link TutorServices#checkGroupFloor}) and the listing review ({@link ListingRevision#textChanged} under the profile's row lock).
 */
@Component
class DefaultGroupClassOffering implements GroupClassOffering {

	private final JdbcClient jdbc;

	private final TutorDirectoryData data;

	private final TutoringSettings settings;

	private final TutorServices services;

	private final ListingRevision revisions;

	private final CountryResolver countries;

	private final java.time.Clock clock;

	DefaultGroupClassOffering(JdbcClient jdbc, TutorDirectoryData data, TutoringSettings settings, TutorServices services, ListingRevision revisions,
			CountryResolver countries, java.time.Clock clock) {
		this.jdbc = jdbc;
		this.data = data;
		this.settings = settings;
		this.services = services;
		this.revisions = revisions;
		this.countries = countries;
		this.clock = clock;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TutorBasics> basics(UUID tutorId) {
		if (tutorId == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("select country_code from tutor_profiles where user_id = :t")
			.param("t", tutorId)
			.query(String.class)
			.optional()
			.map(String::trim)
			.map((country) -> new TutorBasics(tutorId, country, this.countries.forCountry(country).currencyCode(),
					this.data.zoneOf(tutorId, country).getId()));
	}

	@Override
	@Transactional(readOnly = true)
	public List<Integer> durations(String countryCode) {
		return this.settings.durations(countryCode);
	}

	@Override
	@Transactional(readOnly = true)
	public boolean ownSubject(UUID tutorId, UUID tutorSubjectId) {
		if (tutorId == null || tutorSubjectId == null) {
			return false;
		}
		return this.jdbc.sql("select exists (select 1 from tutor_subjects where id = :s and tutor_id = :t)")
			.param("s", tutorSubjectId)
			.param("t", tutorId)
			.query(Boolean.class)
			.single();
	}

	@Override
	@Transactional(readOnly = true)
	public String subjectName(UUID tutorSubjectId) {
		if (tutorSubjectId == null) {
			return null;
		}
		return this.jdbc.sql("select subject_name from tutor_subjects where id = :s").param("s", tutorSubjectId).query(String.class).optional().orElse(null);
	}

	@Override
	@Transactional(readOnly = true)
	public void checkFloor(String countryCode, String mediaFormat, int minutes, int payingLearners, long priceMinor) {
		this.services.checkGroupFloor(countryCode, ServiceMedia.valueOf(mediaFormat), minutes, payingLearners, priceMinor);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<Long> floor(String countryCode, String mediaFormat, int minutes, int payingLearners) {
		return this.services.groupFloor(countryCode, ServiceMedia.valueOf(mediaFormat), minutes, payingLearners);
	}

	@Override
	@Transactional
	public void reviewedContentChanged(UUID tutorId) {
		boolean found = this.jdbc.sql("select user_id from tutor_profiles where user_id = :t for update").param("t", tutorId).query(UUID.class).optional().isPresent();
		if (found) {
			this.revisions.textChanged(tutorId, this.clock.instant());
		}
	}

}

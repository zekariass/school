package com.nemaz.school.tutors.application;

import java.sql.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AgeGroup;
import com.nemaz.school.tutors.application.TutorDirectoryModels.BookingUnavailableReason;
import com.nemaz.school.tutors.application.TutorDirectoryModels.CardService;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryQualification;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryService;
import com.nemaz.school.tutors.application.TutorDirectoryModels.LocationView;
import com.nemaz.school.tutors.application.TutorModels.QualificationType;
import com.nemaz.school.tutors.application.TutorServiceModels.PriceView;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceDelivery;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceMedia;
import com.nemaz.school.tutors.application.TutorServiceModels.TeachingType;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What families read of a tutor's services and verified qualifications (M44): the ACTIVE services with their prices, the lowest price
 * for a card, and whether each can be booked. Plain reads: the callers have decided who may see the tutor
 * ({@link TutorDirectoryAccess#VISIBLE}).
 *
 * <ul>
 * <li>A HOME service is shown only while {@code tutoring.home_enabled} is on in the visitor's country.</li>
 * <li>{@code canBook} is false while {@code tutoring.enabled} is off, and for a service that is open to children (age groups not
 * limited to ADULT) while the tutor has not met the requirements to teach minors ({@link DefaultTutorSafeguardingChecks}). It never
 * says why, and it says nothing about free times.</li>
 * <li>Qualifications are the VERIFIED ones only, as type, title, institution and year: never a document, a status or a note.</li>
 * </ul>
 */
@Component
class TutorServiceReads {

	private final JdbcClient jdbc;

	private final TutoringSettings settings;

	private final DefaultTutorSafeguardingChecks safeguarding;

	private final TutorDirectoryData data;

	TutorServiceReads(JdbcClient jdbc, TutoringSettings settings, DefaultTutorSafeguardingChecks safeguarding, TutorDirectoryData data) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.safeguarding = safeguarding;
		this.data = data;
	}

	/** The tutor's ACTIVE services as a family reads them. */
	List<DirectoryService> services(UUID tutorId, String country) {
		boolean home = this.settings.homeEnabled(country);
		boolean open = this.settings.enabled(country);
		boolean minorsOk = this.safeguarding.mayTeachMinors(List.of(tutorId)).contains(tutorId);
		record Row(UUID id, ServiceDelivery delivery, ServiceMedia media, String description, List<AgeGroup> ages, int notice, int horizon, String travel) {
		}
		List<Row> rows = this.jdbc.sql("""
				select id, delivery_mode, media_format, description, age_groups, min_notice_hours, booking_horizon_days, travel_note from tutor_services
				 where tutor_id = :t and status = 'ACTIVE' and (delivery_mode <> 'HOME' or :home) order by delivery_mode, id""")
			.param("t", tutorId)
			.param("home", home)
			.query((rs, i) -> {
				String media = rs.getString("media_format");
				return new Row(Rows.uuid(rs, "id"), ServiceDelivery.valueOf(rs.getString("delivery_mode")), (media == null) ? null : ServiceMedia.valueOf(media),
						rs.getString("description"), ages(rs.getArray("age_groups")), rs.getInt("min_notice_hours"), rs.getInt("booking_horizon_days"),
						rs.getString("travel_note"));
			})
			.list();
		if (rows.isEmpty()) {
			return List.of();
		}
		Map<UUID, LocationView> locations = new LinkedHashMap<>();
		this.data.locations(tutorId).forEach((l) -> locations.put(l.id(), l));
		List<DirectoryService> services = new ArrayList<>();
		for (Row row : rows) {
			List<String> subjects = this.jdbc.sql("""
					select ts.subject_name from tutor_service_subjects ss join tutor_subjects ts on ts.id = ss.tutor_subject_id
					 where ss.service_id = :s order by lower(ts.subject_name), ts.id""")
				.param("s", row.id())
				.query(String.class)
				.list();
			List<LocationView> areas = this.jdbc.sql("select tutor_location_id from tutor_service_locations where service_id = :s")
				.param("s", row.id())
				.query(UUID.class)
				.list()
				.stream()
				.map(locations::get)
				.filter((l) -> l != null)
				.sorted((a, b) -> Boolean.compare(b.primary(), a.primary()))
				.toList();
			List<PriceView> prices = this.jdbc.sql("select duration_minutes, price_minor, currency_code from tutor_service_prices where service_id = :s order by duration_minutes")
				.param("s", row.id())
				.query((rs, i) -> new PriceView(rs.getInt("duration_minutes"), rs.getLong("price_minor"), rs.getString("currency_code").trim()))
				.list();
			boolean adultsOnly = row.ages().size() == 1 && row.ages().contains(AgeGroup.ADULT);
			boolean canBook = open && (adultsOnly || minorsOk);
			BookingUnavailableReason reason = canBook ? null : (!open ? BookingUnavailableReason.MARKETPLACE_OFF : BookingUnavailableReason.MINORS_REQUIREMENTS_MISSING);
			services.add(new DirectoryService(row.id(), TeachingType.INDIVIDUAL, row.delivery(), row.media(), row.description(), subjects, row.ages(),
					row.notice(), row.horizon(), areas, row.travel(), prices, canBook, reason));
		}
		return services;
	}

	/** The kinds of lesson of several tutors (cards): their ACTIVE services, a HOME one only while home tutorials are on. */
	Map<UUID, List<CardService>> cardServices(Collection<UUID> tutorIds, String country) {
		Map<UUID, List<CardService>> result = new LinkedHashMap<>();
		if (tutorIds.isEmpty()) {
			return result;
		}
		this.jdbc.sql("""
				select tutor_id, delivery_mode, media_format from tutor_services
				 where tutor_id in (:ids) and status = 'ACTIVE' and (delivery_mode <> 'HOME' or :home) order by tutor_id, delivery_mode""")
			.param("ids", tutorIds)
			.param("home", this.settings.homeEnabled(country))
			.query((rs, i) -> {
				String media = rs.getString("media_format");
				result.computeIfAbsent(Rows.uuid(rs, "tutor_id"), (k) -> new ArrayList<>())
					.add(new CardService(TeachingType.INDIVIDUAL, ServiceDelivery.valueOf(rs.getString("delivery_mode")),
							(media == null) ? null : ServiceMedia.valueOf(media)));
				return null;
			})
			.list();
		return result;
	}

	/** The lowest price of each tutor's ACTIVE services (with its length), for cards. */
	Map<UUID, PriceView> startingPrices(Collection<UUID> tutorIds, String country) {
		Map<UUID, PriceView> result = new LinkedHashMap<>();
		if (tutorIds.isEmpty()) {
			return result;
		}
		this.jdbc.sql("""
				select distinct on (s.tutor_id) s.tutor_id, pr.duration_minutes, pr.price_minor, pr.currency_code
				  from tutor_services s join tutor_service_prices pr on pr.service_id = s.id
				 where s.tutor_id in (:ids) and s.status = 'ACTIVE' and (s.delivery_mode <> 'HOME' or :home)
				 order by s.tutor_id, pr.price_minor, pr.duration_minutes""")
			.param("ids", tutorIds)
			.param("home", this.settings.homeEnabled(country))
			.query((rs, i) -> {
				result.put(Rows.uuid(rs, "tutor_id"), new PriceView(rs.getInt("duration_minutes"), rs.getLong("price_minor"), rs.getString("currency_code").trim()));
				return null;
			})
			.list();
		return result;
	}

	/** The VERIFIED qualifications of a tutor: type, title, institution, year. Nothing else. */
	List<DirectoryQualification> qualifications(UUID tutorId) {
		return this.jdbc.sql("""
				select qualification_type, title, institution, year_awarded from tutor_qualifications
				 where tutor_id = :t and verification_status = 'VERIFIED' order by year_awarded desc nulls last, lower(title), id""")
			.param("t", tutorId)
			.query((rs, i) -> new DirectoryQualification(QualificationType.valueOf(rs.getString("qualification_type")), rs.getString("title"),
					rs.getString("institution"), Rows.integer(rs, "year_awarded")))
			.list();
	}

	private static List<AgeGroup> ages(Array array) throws java.sql.SQLException {
		Set<AgeGroup> groups = new LinkedHashSet<>();
		if (array != null) {
			for (Object o : (Object[]) array.getArray()) {
				groups.add(AgeGroup.valueOf((String) o));
			}
		}
		return groups.stream().sorted().toList();
	}

}

package com.nemaz.school.tutors.application;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.tutors.LessonOffers;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link LessonOffers} for the booking module (M46): the ACTIVE service and its price at one length, read live, and whether a start is
 * one the slot computation offers ({@link TutorSlotService#compute} without the tutor's commitments: the bookings' exclusion constraint
 * decides those). A HOME service is offered only while {@code tutoring.home_enabled} is on in the tutor's country.
 */
@Component
class DefaultLessonOffers implements LessonOffers {

	private final JdbcClient jdbc;

	private final TutorDirectoryData data;

	private final TutoringSettings settings;

	private final TutorSlotService slots;

	DefaultLessonOffers(JdbcClient jdbc, TutorDirectoryData data, TutoringSettings settings, TutorSlotService slots) {
		this.jdbc = jdbc;
		this.data = data;
		this.settings = settings;
		this.slots = slots;
	}

	private record Row(Offer offer, int notice, int horizon) {
	}

	private Optional<Row> row(UUID tutorId, UUID serviceId, int durationMinutes) {
		if (tutorId == null || serviceId == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("""
				select s.delivery_mode, s.media_format, s.age_groups, s.buffer_minutes, s.min_notice_hours, s.booking_horizon_days,
				       pr.price_minor, pr.currency_code, p.country_code
				  from tutor_services s
				  join tutor_service_prices pr on pr.service_id = s.id and pr.duration_minutes = :d
				  join tutor_profiles p on p.user_id = s.tutor_id
				 where s.id = :s and s.tutor_id = :t and s.status = 'ACTIVE'""")
			.param("s", serviceId)
			.param("t", tutorId)
			.param("d", durationMinutes)
			.query((rs, i) -> {
				java.sql.Array groups = rs.getArray("age_groups");
				List<String> ages = (groups == null) ? null : Arrays.asList((String[]) groups.getArray());
				boolean children = ages == null || ages.stream().anyMatch((a) -> !"ADULT".equals(a));
				boolean adults = ages == null || ages.contains("ADULT");
				String country = rs.getString("country_code").trim();
				return new Row(new Offer(tutorId, serviceId, rs.getString("delivery_mode"), rs.getString("media_format"), durationMinutes,
						rs.getLong("price_minor"), rs.getString("currency_code").trim(), rs.getInt("buffer_minutes"), children, adults, country, null),
						rs.getInt("min_notice_hours"), rs.getInt("booking_horizon_days"));
			})
			.optional()
			.filter((r) -> !"HOME".equals(r.offer().deliveryMode()) || this.settings.homeEnabled(r.offer().countryCode()))
			.map((r) -> {
				Offer o = r.offer();
				String zone = this.data.zoneOf(tutorId, o.countryCode()).getId();
				return new Row(new Offer(o.tutorId(), o.serviceId(), o.deliveryMode(), o.mediaFormat(), o.durationMinutes(), o.priceMinor(), o.currencyCode(),
						o.bufferMinutes(), o.openToChildren(), o.openToAdults(), o.countryCode(), zone), r.notice(), r.horizon());
			});
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<Offer> offer(UUID tutorId, UUID serviceId, int durationMinutes) {
		return row(tutorId, serviceId, durationMinutes).map(Row::offer);
	}

	@Override
	@Transactional(readOnly = true)
	public boolean openToChildren(UUID serviceId) {
		if (serviceId == null) {
			return false;
		}
		return this.jdbc.sql("""
				select exists (select 1 from tutor_services where id = :s
				                and (age_groups is null or exists (select 1 from unnest(age_groups) g where g <> 'ADULT')))""")
			.param("s", serviceId)
			.query(Boolean.class)
			.single();
	}

	@Override
	@Transactional(readOnly = true)
	public boolean offersStart(UUID tutorId, UUID serviceId, int durationMinutes, Instant startsAt) {
		Row row = row(tutorId, serviceId, durationMinutes).orElse(null);
		if (row == null || startsAt == null) {
			return false;
		}
		Offer o = row.offer();
		return this.slots
			.compute(tutorId, ZoneId.of(o.timeZone()), row.notice(), row.horizon(), o.bufferMinutes(), durationMinutes, startsAt,
					startsAt.plus(Duration.ofMinutes(1)), false)
			.stream()
			.anyMatch((s) -> s.startsAt().equals(startsAt));
	}

}

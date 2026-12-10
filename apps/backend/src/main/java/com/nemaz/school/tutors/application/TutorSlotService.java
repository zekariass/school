package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutors.BusyTimes;
import com.nemaz.school.tutors.BusyTimes.Busy;
import com.nemaz.school.tutors.application.TutorDirectoryAccess.Audience;
import com.nemaz.school.tutors.application.TutorDirectoryModels.BookableSlot;
import com.nemaz.school.tutors.application.TutorDirectoryModels.BookableSlots;
import com.nemaz.school.tutors.application.TutorServiceModels.PriceView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code GET /tutor-directory/tutors/{id}/services/{serviceId}/slots} (M44, read only): when a family can ask for one lesson of one
 * service. The same audience as the profile read (a verified adult of the tutor's country, the tutor in the directory, a student is
 * 404), plus its own rate limit; the computation is {@link SlotCalculator}. Nothing is reserved or written: booking (holds, the
 * database's no-overlap rule) is a later milestone, which also adds the tutor's lessons to {@link BusyTimes}.
 */
@Service
@Transactional(readOnly = true)
public class TutorSlotService {

	/** The widest range one call may ask for. */
	public static final int MAX_DAYS = 14;

	private static final int SLOTS_PER_HOUR = 300;

	private final JdbcClient jdbc;

	private final TutorDirectoryAccess access;

	private final TutorDirectoryData data;

	private final TutoringSettings settings;

	private final List<BusyTimes> busy;

	private final RateLimiter limiter;

	private final Clock clock;

	TutorSlotService(JdbcClient jdbc, TutorDirectoryAccess access, TutorDirectoryData data, TutoringSettings settings, List<BusyTimes> busy, RateLimiter limiter,
			Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.data = data;
		this.settings = settings;
		this.busy = busy;
		this.limiter = limiter;
		this.clock = clock;
	}

	public BookableSlots slots(CurrentUser user, UUID tutorId, UUID serviceId, int duration, Instant from, Instant to) {
		Audience audience = this.access.requireBrowser(user);
		this.limiter.consume("tutor-directory-slots", user.userId().toString(), SLOTS_PER_HOUR, Duration.ofHours(1), TutorDirectoryService.RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		if (!to.isAfter(from) || Duration.between(from, to).compareTo(Duration.ofDays(MAX_DAYS)) > 0) {
			throw ApiException.badRequest("tutoring.slots_range_invalid");
		}
		boolean listed = this.jdbc.sql("""
				select exists (select 1 from tutor_profiles p join users u on u.id = p.user_id
				                where p.user_id = :id and p.country_code = :country and\s""" + TutorDirectoryAccess.VISIBLE + ")")
			.param("id", tutorId)
			.param("country", audience.countryCode())
			.param("listingNow", this.access.now())
			.query(Boolean.class)
			.single();
		if (!listed) {
			throw ApiException.notFound("tutor.directory_not_found");
		}
		record Service(int notice, int horizon, int buffer, PriceView price) {
		}
		boolean home = this.settings.homeEnabled(audience.countryCode());
		Service service = this.jdbc.sql("""
				select s.min_notice_hours, s.booking_horizon_days, s.buffer_minutes, pr.duration_minutes, pr.price_minor, pr.currency_code
				  from tutor_services s join tutor_service_prices pr on pr.service_id = s.id and pr.duration_minutes = :d
				 where s.id = :s and s.tutor_id = :t and s.status = 'ACTIVE' and (s.delivery_mode <> 'HOME' or :home)""")
			.param("s", serviceId)
			.param("t", tutorId)
			.param("d", duration)
			.param("home", home)
			.query((rs, i) -> new Service(rs.getInt("min_notice_hours"), rs.getInt("booking_horizon_days"), rs.getInt("buffer_minutes"),
					new PriceView(rs.getInt("duration_minutes"), rs.getLong("price_minor"), rs.getString("currency_code").trim())))
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.service_not_found"));
		ZoneId zone = this.data.zoneOf(tutorId, audience.countryCode());
		List<BookableSlot> slots = compute(tutorId, zone, service.notice(), service.horizon(), service.buffer(), duration, from, to, true)
			.stream()
			.map((s) -> new BookableSlot(s.startsAt(), s.endsAt()))
			.toList();
		return new BookableSlots(tutorId, serviceId, duration, zone.getId(), from, to, service.price(), slots);
	}

	/**
	 * The starts of one service and length in {@code [from, to)}: the weekly windows minus days off, notice and horizon and, when
	 * {@code withBusy}, minus the tutor's commitments ({@link BusyTimes}). The booking module asks without the commitments
	 * ({@link DefaultLessonOffers}): whether a time is still free is the exclusion constraint's answer there.
	 */
	List<SlotCalculator.Slot> compute(UUID tutorId, ZoneId zone, int notice, int horizon, int buffer, int duration, Instant from, Instant to, boolean withBusy) {
		List<SlotCalculator.Window> windows = this.jdbc.sql("select day_of_week, start_time, end_time, timezone from tutor_availability where tutor_id = :t and is_active")
			.param("t", tutorId)
			.query((rs, i) -> new SlotCalculator.Window(DayOfWeek.of(rs.getInt("day_of_week")), rs.getObject("start_time", LocalTime.class),
					rs.getObject("end_time", LocalTime.class), ZoneId.of(rs.getString("timezone"))))
			.list();
		// days off that end a day or more before the range starts cannot matter
		LocalDate firstDay = LocalDate.ofInstant(from, zone).minusDays(2);
		List<SlotCalculator.TimeOff> timeOff = this.jdbc.sql("""
				select starts_on, ends_on, start_time, end_time, time_zone from tutor_availability_exceptions
				 where tutor_id = :t and ends_on >= :firstDay and starts_on <= :lastDay""")
			.param("t", tutorId)
			.param("firstDay", firstDay)
			.param("lastDay", LocalDate.ofInstant(to, zone).plusDays(2))
			.query((rs, i) -> new SlotCalculator.TimeOff(rs.getObject("starts_on", LocalDate.class), rs.getObject("ends_on", LocalDate.class),
					rs.getObject("start_time", LocalTime.class), rs.getObject("end_time", LocalTime.class), ZoneId.of(rs.getString("time_zone"))))
			.list();
		// the tutor's other commitments (a buffer's width either side of the range, so a lesson just outside it still blocks the edge)
		List<Busy> busyTimes = new ArrayList<>();
		if (withBusy) {
			Duration reach = Duration.ofMinutes((long) buffer + duration);
			for (BusyTimes source : this.busy) {
				busyTimes.addAll(source.busy(tutorId, from.minus(reach), to.plus(reach)));
			}
		}
		return SlotCalculator.compute(new SlotCalculator.Params(windows, timeOff, busyTimes, duration, buffer, notice, horizon, this.clock.instant(), from, to));
	}

}

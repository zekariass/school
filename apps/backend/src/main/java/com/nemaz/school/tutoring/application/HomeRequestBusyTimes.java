package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tutors.BusyTimes;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lessons agreed in ACCEPTED home requests are commitments of the tutor (M48): {@link BusyTimes} reports each, tutor-wide, widened by the
 * buffer of the service it was agreed for (kept on the request when it was made), so the bookable slots of the online services never
 * offer a time the tutor has promised at a family's home. Instants only: no request, family or child is named.
 * <p>
 * <b>Integration with the online bookings (M46):</b> the booking milestone's exclusion constraint works on its own shared table
 * ({@code tutor_time_blocks}); this milestone does not write to it (it is not part of this change), so the database does not itself
 * stop an online hold from overlapping an agreed home lesson. The slot computation and this module's acceptance check ({@code tutoring.home_times_busy})
 * both read {@link BusyTimes}; when M46 and M48 are merged the agreement should also write its lessons as blocks.
 */
@Component
@Transactional(readOnly = true)
class HomeRequestBusyTimes implements BusyTimes {

	private final JdbcClient jdbc;

	HomeRequestBusyTimes(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public List<Busy> busy(UUID tutorId, Instant from, Instant to) {
		return this.jdbc.sql("""
				select t.starts_at - make_interval(mins => r.buffer_minutes::int) as busy_from,
				       t.starts_at + make_interval(mins => t.duration_minutes::int + r.buffer_minutes::int) as busy_to
				  from tutoring_home_request_times t join tutoring_home_requests r on r.id = t.request_id
				 where r.tutor_id = :t and r.status = 'ACCEPTED' and t.kind = 'AGREED'
				   and t.starts_at - make_interval(mins => r.buffer_minutes::int) < :to
				   and t.starts_at + make_interval(mins => t.duration_minutes::int + r.buffer_minutes::int) > :from""")
			.param("t", tutorId)
			.param("from", Timestamp.from(from))
			.param("to", Timestamp.from(to))
			.query((rs, i) -> new Busy(Rows.instant(rs, "busy_from"), Rows.instant(rs, "busy_to")))
			.list();
	}

}

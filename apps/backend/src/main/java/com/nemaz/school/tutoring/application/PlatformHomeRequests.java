package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Operations' view of home tutorial requests (M49, {@code platform.tutoring.manage}): <b>ids, states, codes and times only</b>. The
 * family's address, the requirements text, the learner's name and the agreed lesson times are never selected here (the address is read only
 * by the two people of the request, M48).
 */
@Service
@Transactional(readOnly = true)
public class PlatformHomeRequests {

	@Schema(name = "TutoringPlatformHomeRequest", description = """
			A home tutorial request for platform operations: ids, the tutor's country, the state, who closed it and why (codes), when; never an \\
			address, the requirements, a name or the lesson times""")
	public record PlatformHomeRequestView(UUID id, UUID tutorId, UUID requestedBy, String countryCode, String status, String closedBy, String reasonCode,
			Instant createdAt, Instant acceptedAt, Instant closedAt, Instant expiresAt) {
	}

	private final JdbcClient jdbc;

	PlatformHomeRequests(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public CursorPage<PlatformHomeRequestView> list(String status, UUID tutorId, String countryCode, String cursor, Integer limit) {
		if (status != null && !status.matches("^(REQUESTED|ACCEPTED|DECLINED|PROPOSED|COMPLETED|CANCELLED)$")) {
			throw ApiException.badRequest("tutoring.home_request_status_invalid");
		}
		int n = Cursors.clampLimit(limit);
		Instant at = null;
		UUID after = null;
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				at = Instant.parse(parts.get(0));
				after = UUID.fromString(parts.get(1));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<PlatformHomeRequestView> rows = this.jdbc.sql("""
				select r.id, r.tutor_id, r.requested_by, p.country_code, r.status, r.closed_by, r.reason_code, r.created_at, r.accepted_at, r.closed_at,
				       r.expires_at
				  from tutoring_home_requests r join tutor_profiles p on p.user_id = r.tutor_id
				 where (cast(:st as text) is null or r.status = :st) and (cast(:t as uuid) is null or r.tutor_id = :t)
				   and (cast(:c as text) is null or p.country_code = :c)
				   and (cast(:at as timestamptz) is null or (r.created_at, r.id) < (:at, :after))
				 order by r.created_at desc, r.id desc limit :n""")
			.param("st", status)
			.param("t", tutorId)
			.param("c", countryCode)
			.param("at", BookingStore.ts(at))
			.param("after", after)
			.param("n", n + 1)
			.query((rs, i) -> new PlatformHomeRequestView(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), Rows.uuid(rs, "requested_by"),
					rs.getString("country_code").trim(), rs.getString("status"), rs.getString("closed_by"), rs.getString("reason_code"),
					Rows.instant(rs, "created_at"), Rows.instant(rs, "accepted_at"), Rows.instant(rs, "closed_at"), Rows.instant(rs, "expires_at")))
			.list();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.createdAt().toString(), v.id().toString()));
	}

}

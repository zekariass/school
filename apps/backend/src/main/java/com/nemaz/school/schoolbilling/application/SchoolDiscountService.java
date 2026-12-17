package com.nemaz.school.schoolbilling.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.CreateDiscountRequest;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.DiscountReason;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.DiscountState;
import com.nemaz.school.schoolbilling.application.SchoolBillingModels.DiscountView;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.TenantDirectory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-school discounts ({@code school_billing_discounts}, M31), set by a platform billing person ({@code platform.billing.manage}): a
 * percentage off the school's plan with a reason code, from a day and optionally until one, in the school's own zone. A discount
 * applies to the invoices issued while it is in force and never to one already issued (the invoice copies it). It is revoked, never
 * edited or deleted (a trigger refuses it); at most one discount of a school that is not revoked covers any day (an exclusion
 * constraint, 409 {@code school_billing.discount_overlaps}). The optional note lives only in its row: audit rows carry ids, codes and
 * the percentage.
 */
@Service
@Transactional
public class SchoolDiscountService {

	private static final String COLUMNS = """
			d.id, d.school_id, s.name as school_name, d.percent_bp, d.reason_code, d.note, d.starts_on, d.ends_on, d.created_at, d.revoked_at""";

	private static final String FROM = " from school_billing_discounts d join schools s on s.id = d.school_id";

	private final JdbcClient jdbc;

	private final SchoolBillingLock lock;

	private final CountryResolver countries;

	private final TenantDirectory tenants;

	private final AuditLog audit;

	private final Clock clock;

	SchoolDiscountService(JdbcClient jdbc, SchoolBillingLock lock, CountryResolver countries, TenantDirectory tenants, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.lock = lock;
		this.countries = countries;
		this.tenants = tenants;
		this.audit = audit;
		this.clock = clock;
	}

	/** The discount in force on the school's today, if any (the newest that started, not revoked, not ended). */
	@Transactional(readOnly = true)
	public Optional<DiscountView> inForce(UUID schoolId) {
		LocalDate today = today(schoolId);
		return this.jdbc.sql("select " + COLUMNS + FROM + " " + """
				 where d.school_id = :school and d.revoked_at is null and d.starts_on <= :today and (d.ends_on is null or d.ends_on >= :today)
				 order by d.starts_on desc limit 1""")
			.param("school", schoolId)
			.param("today", java.sql.Date.valueOf(today))
			.query((rs, i) -> view(rs, today))
			.optional();
	}

	/** A school's discounts, newest first (the history included). 404 {@code school.not_found} for an unknown school. */
	@Transactional(readOnly = true)
	public List<DiscountView> forSchool(UUID schoolId) {
		requireSchool(schoolId);
		LocalDate today = today(schoolId);
		return this.jdbc.sql("select " + COLUMNS + FROM + " where d.school_id = :school order by d.starts_on desc, d.id desc")
			.param("school", schoolId)
			.query((rs, i) -> view(rs, today))
			.list();
	}

	/** Every discount that is not revoked and not ended (any school), newest first (keyset): the console's overview. */
	@Transactional(readOnly = true)
	public CursorPage<DiscountView> current(String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		List<String> after = (cursor != null) ? Cursors.decode(cursor, 2) : null;
		Instant now = this.clock.instant();
		// "not ended" against the earliest possible local date of any zone: the state of each row is computed in its school's zone
		var sql = this.jdbc.sql("select " + COLUMNS + FROM + " where d.revoked_at is null and (d.ends_on is null or d.ends_on >= cast(:floor as date))"
				+ ((after != null) ? " and (d.created_at, d.id) < (cast(:at as timestamptz), cast(:id as uuid))" : "")
				+ " order by d.created_at desc, d.id desc limit :limit")
			.param("floor", java.sql.Date.valueOf(LocalDate.ofInstant(now, java.time.ZoneOffset.UTC).minusDays(1)))
			.param("limit", size + 1);
		if (after != null) {
			sql = sql.param("at", Timestamp.from(parseInstant(after.get(0)))).param("id", parseId(after.get(1)));
		}
		List<DiscountView> rows = sql.query((rs, i) -> view(rs, today(Rows.uuid(rs, "school_id")))).list();
		return CursorPage.fromOverfetch(rows, size, (d) -> Cursors.encode(d.createdAt().toString(), d.id().toString()));
	}

	/** Gives the school a discount. 404 unknown school, 400 dates, 409 an overlap with another discount that is not revoked. */
	public DiscountView create(CurrentUser user, UUID schoolId, CreateDiscountRequest r) {
		requireSchool(schoolId);
		// the school's billing lock: an invoice issued meanwhile reads the discount either before or after, never half of it
		this.lock.lock(schoolId);
		LocalDate today = today(schoolId);
		LocalDate starts = (r.startsOn() != null) ? r.startsOn() : today;
		if (starts.isBefore(today)) {
			throw ApiException.badRequest("school_billing.discount_in_past");
		}
		if (r.endsOn() != null && r.endsOn().isBefore(starts)) {
			throw ApiException.badRequest("school_billing.discount_window_invalid");
		}
		if (starts.isAfter(today.plusYears(2)) || (r.endsOn() != null && r.endsOn().isAfter(starts.plusYears(5)))) {
			throw ApiException.badRequest("school_billing.discount_window_invalid");
		}
		String note = (r.note() == null || r.note().isBlank()) ? null : r.note().strip();
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into school_billing_discounts (id, school_id, percent_bp, reason_code, note, starts_on, ends_on, created_by)
					values (:id, :school, :bp, :reason, :note, :starts, :ends, :by)""")
				.param("id", id)
				.param("school", schoolId)
				.param("bp", r.percentBasisPoints())
				.param("reason", r.reasonCode().name())
				.param("note", note)
				.param("starts", java.sql.Date.valueOf(starts))
				.param("ends", (r.endsOn() != null) ? java.sql.Date.valueOf(r.endsOn()) : null)
				.param("by", user.userId())
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw ApiException.conflict("school_billing.discount_overlaps");
		}
		this.audit.record(AuditEntry.of("school_billing.discount.create", AuditOutcome.SUCCESS)
			.target("school_billing_discount", id)
			.school(schoolId)
			.metadata("percentBasisPoints", r.percentBasisPoints())
			.metadata("reason", r.reasonCode().name())
			.metadata("startsOn", starts.toString())
			.metadata("endsOn", (r.endsOn() != null) ? r.endsOn().toString() : null)
			.metadata("hasNote", note != null));
		return get(id);
	}

	/** Revokes a discount (from now on it applies to no new invoice). 404 unknown, 409 {@code school_billing.discount_revoked}. */
	public DiscountView revoke(CurrentUser user, UUID schoolId, UUID discountId) {
		requireSchool(schoolId);
		this.lock.lock(schoolId);
		int n = this.jdbc.sql("""
				update school_billing_discounts set revoked_at = :now, revoked_by = :by where id = :id and school_id = :school and revoked_at is null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("by", user.userId())
			.param("id", discountId)
			.param("school", schoolId)
			.update();
		if (n == 0) {
			boolean exists = this.jdbc.sql("select exists (select 1 from school_billing_discounts where id = :id and school_id = :school)")
				.param("id", discountId)
				.param("school", schoolId)
				.query(Boolean.class)
				.single();
			throw exists ? ApiException.conflict("school_billing.discount_revoked") : ApiException.notFound("school_billing.discount_not_found");
		}
		this.audit.record(AuditEntry.of("school_billing.discount.revoke", AuditOutcome.SUCCESS).target("school_billing_discount", discountId).school(schoolId));
		return get(discountId);
	}

	private DiscountView get(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + FROM + " where d.id = :id")
			.param("id", id)
			.query((rs, i) -> view(rs, today(Rows.uuid(rs, "school_id"))))
			.single();
	}

	private static DiscountView view(ResultSet rs, LocalDate today) throws SQLException {
		LocalDate starts = Rows.date(rs, "starts_on");
		LocalDate ends = Rows.date(rs, "ends_on");
		Instant revoked = Rows.instant(rs, "revoked_at");
		DiscountState state = (revoked != null) ? DiscountState.REVOKED
				: starts.isAfter(today) ? DiscountState.SCHEDULED : (ends != null && ends.isBefore(today)) ? DiscountState.ENDED : DiscountState.ACTIVE;
		return new DiscountView(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), rs.getString("school_name"), rs.getInt("percent_bp"),
				DiscountReason.valueOf(rs.getString("reason_code")), rs.getString("note"), starts, ends, state, Rows.instant(rs, "created_at"), revoked);
	}

	private void requireSchool(UUID schoolId) {
		if (this.tenants.school(schoolId).isEmpty()) {
			throw ApiException.notFound("school.not_found");
		}
	}

	private LocalDate today(UUID schoolId) {
		return LocalDate.ofInstant(this.clock.instant(), this.countries.schoolZone(schoolId));
	}

	private static Instant parseInstant(String text) {
		try {
			return Instant.parse(text);
		}
		catch (RuntimeException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	private static UUID parseId(String text) {
		try {
			return UUID.fromString(text);
		}
		catch (RuntimeException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

}

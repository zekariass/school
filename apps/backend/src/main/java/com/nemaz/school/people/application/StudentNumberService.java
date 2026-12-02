package com.nemaz.school.people.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Constraints;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.people.StudentNumbers;
import com.nemaz.school.people.application.StudentNumberFormat.ResetPolicy;
import com.nemaz.school.tenancy.FeatureService;
import com.nemaz.school.tenancy.TenantDirectory;
import com.nemaz.school.tenancy.TenantDirectory.CampusRef;
import com.nemaz.school.tenancy.TenantDirectory.SchoolRef;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Student numbers (M35 steps 1 and 2, Database_Design §4.35, D21).
 * <ul>
 * <li><b>Formats:</b> one active format per school and campus ({@code student_number_formats}); a campus without its own uses the
 * school's. A format is never edited: a new one replaces the active one and the sequence continues (the counter is per campus and
 * year, not per prefix). Switched on with the feature {@code idcards}; managed with {@code school.idcards.manage}.</li>
 * <li><b>Allocation</b> ({@link #allocate}): inside the admission transaction, the counter row of the scope is locked
 * ({@code select ... for update}) and the next free number is taken; a number already used (typed by hand, imported) is skipped,
 * the unique index {@code ux_school_student_number} stays the final guard. The counter never goes back, so a number is never
 * reused, not even after a withdrawal.</li>
 * <li><b>Bulk generation</b> for students without a number: a dry run lists the order (admission date, then name key, then id: the
 * same every time) with the first and last number; the second call carries the count it was shown and numbers them, in one
 * transaction under a school-wide lock, in batches of at most {@value #BATCH_MAX}. A rerun finds nothing left: idempotent.</li>
 * </ul>
 * A number is an identifier only: never a credential, never in a URL, never in an audit row (counts and ids only).
 */
@Service
@Transactional
public class StudentNumberService implements StudentNumbers {

	static final String FEATURE = "idcards";

	static final int BATCH_MAX = 5000;

	static final int PREVIEW_ITEMS = 200;

	private static final int COLLISION_GUARD = 100_000;

	private final JdbcClient jdbc;

	private final SchoolGate gate;

	private final FeatureService features;

	private final TenantDirectory directory;

	private final AuditLog audit;

	private final Clock clock;

	StudentNumberService(JdbcClient jdbc, SchoolGate gate, FeatureService features, TenantDirectory directory, AuditLog audit,
			Clock clock) {
		this.jdbc = jdbc;
		this.gate = gate;
		this.features = features;
		this.directory = directory;
		this.audit = audit;
		this.clock = clock;
	}

	// --- allocation -----------------------------------------------------------------------------

	@Override
	public Optional<String> allocate(UUID schoolId, UUID campusId, LocalDate admissionOn) {
		if (!this.features.isEnabled(FEATURE, schoolId)) {
			return Optional.empty();
		}
		StudentNumberFormat format = activeFormat(schoolId, campusId).orElse(null);
		if (format == null) {
			return Optional.empty();
		}
		int year = (admissionOn != null) ? admissionOn.getYear() : LocalDate.now(this.clock.withZone(zoneOf(schoolId))).getYear();
		String scope = format.scopeKey(year);
		long next = lockCounter(schoolId, scope);
		for (int i = 0; i < COLLISION_GUARD; i++) {
			String number = format.render(year, next++);
			if (!numberUsed(schoolId, number)) {
				setCounter(schoolId, scope, next);
				return Optional.of(number);
			}
		}
		throw ApiException.conflict("student_number.sequence_exhausted");
	}

	// --- formats --------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<StudentNumberFormatView> formats(CurrentUser user, UUID schoolId) {
		requireManage(user, schoolId);
		int year = LocalDate.now(this.clock.withZone(zoneOf(schoolId))).getYear();
		return this.jdbc.sql(FORMAT_SELECT + " where school_id = :s order by created_at desc, id desc limit 50")
			.param("s", schoolId)
			.query(StudentNumberService::format)
			.list()
			.stream()
			.map((f) -> view(f, year))
			.toList();
	}

	/** Sets a new active format (the previous one of the same campus scope stays as history, inactive). */
	public StudentNumberFormatView createFormat(CurrentUser user, UUID schoolId, CreateStudentNumberFormat r) {
		requireManage(user, schoolId);
		StudentNumberFormat draft = draft(schoolId, r);
		AdvisoryLocks.acquire(this.jdbc, "student-number-format:" + schoolId);
		int deactivated = this.jdbc.sql("""
				update student_number_formats set is_active = false, updated_at = now(), version = version + 1
				where school_id = :s and is_active and campus_id is not distinct from cast(:c as uuid)""")
			.param("s", schoolId)
			.param("c", draft.campusId())
			.update();
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into student_number_formats (id, school_id, campus_id, prefix, include_year, seq_width, check_digit, reset_policy,
				                                    is_active, created_by)
				values (:id, :s, :c, :prefix, :year, :width, :check, :reset, true, :by)""")
			.param("id", id)
			.param("s", schoolId)
			.param("c", draft.campusId())
			.param("prefix", draft.prefix())
			.param("year", draft.includeYear())
			.param("width", draft.seqWidth())
			.param("check", draft.checkDigit())
			.param("reset", draft.resetPolicy().name())
			.param("by", user.userId())
			.update();
		this.audit.record(AuditEntry.of("student_number.format.create", AuditOutcome.SUCCESS)
			.target("student_number_format", id)
			.school(schoolId)
			.metadata("campusId", (draft.campusId() != null) ? draft.campusId().toString() : null)
			.metadata("replacedFormats", deactivated));
		int year = LocalDate.now(this.clock.withZone(zoneOf(schoolId))).getYear();
		return view(this.jdbc.sql(FORMAT_SELECT + " where id = :id").param("id", id).query(StudentNumberService::format).single(), year);
	}

	/** Takes the format out of use (the school then numbers nothing until a new one is set); 404 for a format of another school. */
	public StudentNumberFormatView deactivateFormat(CurrentUser user, UUID schoolId, UUID formatId) {
		requireManage(user, schoolId);
		StudentNumberFormat existing = this.jdbc.sql(FORMAT_SELECT + " where id = :id and school_id = :s for update")
			.param("id", formatId)
			.param("s", schoolId)
			.query(StudentNumberService::format)
			.optional()
			.orElseThrow(() -> ApiException.notFound("student_number.format_not_found"));
		if (!existing.active()) {
			throw ApiException.conflict("student_number.format_inactive");
		}
		this.jdbc.sql("update student_number_formats set is_active = false, updated_at = now(), version = version + 1 where id = :id")
			.param("id", formatId)
			.update();
		this.audit.record(AuditEntry.of("student_number.format.deactivate", AuditOutcome.SUCCESS)
			.target("student_number_format", formatId)
			.school(schoolId));
		int year = LocalDate.now(this.clock.withZone(zoneOf(schoolId))).getYear();
		return view(this.jdbc.sql(FORMAT_SELECT + " where id = :id").param("id", formatId).query(StudentNumberService::format).single(),
				year);
	}

	/** What numbers a format would give, without saving it and without touching a counter. */
	@Transactional(readOnly = true)
	public StudentNumberFormatPreview preview(CurrentUser user, UUID schoolId, CreateStudentNumberFormat r, Integer year) {
		requireManage(user, schoolId);
		StudentNumberFormat draft = draft(schoolId, r);
		int y = (year != null) ? year : LocalDate.now(this.clock.withZone(zoneOf(schoolId))).getYear();
		if (y < 1990 || y > 2200) {
			throw ApiException.badRequest("validation.invalid");
		}
		return new StudentNumberFormatPreview(y, List.of(draft.render(y, 1), draft.render(y, 2), draft.render(y, Math.min(42, draft.maxSequence()))));
	}

	// --- bulk generation ------------------------------------------------------------------------

	/**
	 * Numbers the students without one. {@code dryRun} (the default) changes nothing and lists the order; a run needs the
	 * {@code expectedCount} of the dry run (409 {@code student_number.generation_changed} when the school changed since) and numbers
	 * at most {@value #BATCH_MAX} students per call.
	 */
	public StudentNumberGenerationResult generate(CurrentUser user, UUID schoolId, StudentNumberGenerationRequest request) {
		requireManage(user, schoolId);
		boolean dry = request == null || request.dryRun() == null || request.dryRun();
		if (!dry && request.expectedCount() == null) {
			throw ApiException.badRequest("validation.required");
		}
		if (!dry) {
			AdvisoryLocks.acquire(this.jdbc, "student-number-generation:" + schoolId);
		}
		ZoneId zone = zoneOf(schoolId);
		List<Candidate> candidates = this.jdbc.sql("""
				select ss.id as enrollment_id, ss.student_id, ss.campus_id, ss.admission_on, ss.created_at, u.display_name
				from school_students ss
				join users u on u.id = ss.student_id
				join student_profiles sp on sp.user_id = ss.student_id
				where ss.school_id = :s and ss.status in ('PENDING', 'ACTIVE') and ss.student_number is null
				order by coalesce(ss.admission_on, (ss.created_at at time zone 'UTC')::date), sp.name_fold nulls last, ss.id"""
				+ (dry ? "" : " for update of ss"))
			.param("s", schoolId)
			.query((rs, i) -> new Candidate(Rows.uuid(rs, "enrollment_id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "campus_id"),
					Rows.date(rs, "admission_on"), Rows.instant(rs, "created_at"), rs.getString("display_name")))
			.list();
		Map<UUID, Optional<StudentNumberFormat>> formats = new HashMap<>();
		List<Candidate> numbered = new ArrayList<>();
		for (Candidate c : candidates) {
			if (formats.computeIfAbsent(c.campusId(), (campus) -> activeFormat(schoolId, campus)).isPresent()) {
				numbered.add(c);
			}
		}
		int total = numbered.size();
		int skipped = candidates.size() - total;
		if (!dry && request.expectedCount() != total) {
			throw ApiException.conflict("student_number.generation_changed");
		}
		List<Candidate> batch = numbered.subList(0, Math.min(total, BATCH_MAX));
		Set<String> taken = new HashSet<>(this.jdbc.sql("select student_number from school_students where school_id = :s and student_number is not null")
			.param("s", schoolId)
			.query(String.class)
			.list());
		Map<String, Long> counters = new TreeMap<>();
		List<StudentNumberGenerationItem> items = new ArrayList<>();
		String first = null;
		String last = null;
		for (Candidate c : batch) {
			StudentNumberFormat format = formats.get(c.campusId()).orElseThrow();
			int year = (c.admissionOn() != null) ? c.admissionOn().getYear() : c.createdAt().atZone(zone).getYear();
			String scope = format.scopeKey(year);
			long next = counters.computeIfAbsent(scope, (key) -> dry ? peekCounter(schoolId, key) : lockCounter(schoolId, key));
			String number;
			int guard = 0;
			do {
				number = format.render(year, next++);
				if (++guard > COLLISION_GUARD) {
					throw ApiException.conflict("student_number.sequence_exhausted");
				}
			}
			while (taken.contains(number));
			taken.add(number);
			counters.put(scope, next);
			first = (first == null) ? number : first;
			last = number;
			if (items.size() < PREVIEW_ITEMS) {
				items.add(new StudentNumberGenerationItem(c.studentId(), c.displayName(), number));
			}
			if (!dry) {
				try {
					this.jdbc.sql("""
							update school_students set student_number = :n, updated_at = now(), version = version + 1
							where id = :id and student_number is null""")
						.param("n", number)
						.param("id", c.enrollmentId())
						.update();
				}
				catch (DataIntegrityViolationException ex) {
					if (Constraints.violated(ex, "ux_school_student_number")) {
						throw ApiException.conflict("student.number_taken");
					}
					throw ex;
				}
			}
		}
		if (!dry) {
			counters.forEach((scope, next) -> setCounter(schoolId, scope, next));
			this.audit.record(AuditEntry.of("student_number.generate", AuditOutcome.SUCCESS)
				.target("school", schoolId)
				.school(schoolId)
				.metadata("numbered", batch.size())
				.metadata("remaining", total - batch.size())
				.metadata("withoutFormat", skipped));
		}
		return new StudentNumberGenerationResult(dry, total, batch.size(), skipped, first, last, items, batch.size() > items.size());
	}

	// --- internals ------------------------------------------------------------------------------

	private void requireManage(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_IDCARDS_MANAGE);
		if (!this.features.isEnabled(FEATURE, schoolId)) {
			throw ApiException.forbidden("idcard.feature_disabled");
		}
	}

	private StudentNumberFormat draft(UUID schoolId, CreateStudentNumberFormat r) {
		UUID campusId = r.campusId();
		if (campusId != null) {
			CampusRef campus = this.directory.campus(campusId).filter((c) -> c.schoolId().equals(schoolId)).orElse(null);
			if (campus == null) {
				throw ApiException.notFound("campus.not_found");
			}
		}
		ResetPolicy reset = ResetPolicy.NEVER;
		if (r.resetPolicy() != null) {
			try {
				reset = ResetPolicy.valueOf(r.resetPolicy().toUpperCase(Locale.ROOT));
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("validation.invalid");
			}
		}
		String prefix = (r.prefix() == null) ? "" : r.prefix().strip().toUpperCase(Locale.ROOT);
		int width = (r.seqWidth() != null) ? r.seqWidth() : 5;
		boolean includeYear = (r.includeYear() == null) || r.includeYear();
		if (!prefix.matches("^[A-Z0-9]{0,12}$") || width < 3 || width > 9) {
			throw ApiException.badRequest("validation.invalid");
		}
		if (reset == ResetPolicy.YEARLY && !includeYear) {
			throw ApiException.badRequest("student_number.yearly_needs_year");
		}
		return new StudentNumberFormat(null, schoolId, campusId, prefix, includeYear, width, (r.checkDigit() == null) || r.checkDigit(),
				reset, true);
	}

	/** The campus's active format, else the school's; empty when the school has none. */
	Optional<StudentNumberFormat> activeFormat(UUID schoolId, UUID campusId) {
		return this.jdbc.sql(FORMAT_SELECT + """
				 where school_id = :s and is_active and (campus_id = cast(:c as uuid) or campus_id is null)
				order by (campus_id is null) limit 1""")
			.param("s", schoolId)
			.param("c", campusId)
			.query(StudentNumberService::format)
			.optional();
	}

	private long lockCounter(UUID schoolId, String scope) {
		this.jdbc.sql("insert into student_number_counters (school_id, scope_key) values (:s, :k) on conflict do nothing")
			.param("s", schoolId)
			.param("k", scope)
			.update();
		return this.jdbc.sql("select next_value from student_number_counters where school_id = :s and scope_key = :k for update")
			.param("s", schoolId)
			.param("k", scope)
			.query(Long.class)
			.single();
	}

	private long peekCounter(UUID schoolId, String scope) {
		return this.jdbc.sql("select next_value from student_number_counters where school_id = :s and scope_key = :k")
			.param("s", schoolId)
			.param("k", scope)
			.query(Long.class)
			.optional()
			.orElse(1L);
	}

	private void setCounter(UUID schoolId, String scope, long next) {
		this.jdbc.sql("update student_number_counters set next_value = greatest(next_value, :n) where school_id = :s and scope_key = :k")
			.param("n", next)
			.param("s", schoolId)
			.param("k", scope)
			.update();
	}

	private boolean numberUsed(UUID schoolId, String number) {
		return this.jdbc.sql("select exists (select 1 from school_students where school_id = :s and student_number = :n)")
			.param("s", schoolId)
			.param("n", number)
			.query(Boolean.class)
			.single();
	}

	private ZoneId zoneOf(UUID schoolId) {
		try {
			return this.directory.school(schoolId).map(SchoolRef::timezone).map(ZoneId::of).orElse(ZoneId.of("UTC"));
		}
		catch (RuntimeException ex) {
			return ZoneId.of("UTC");
		}
	}

	private StudentNumberFormatView view(StudentNumberFormat f, int year) {
		String next = null;
		if (f.active()) {
			long value = peekCounter(f.schoolId(), f.scopeKey(year));
			next = (value <= f.maxSequence()) ? f.render(year, value) : null;
		}
		Instant created = this.jdbc.sql("select created_at from student_number_formats where id = :id")
			.param("id", f.id())
			.query((rs, i) -> Rows.instant(rs, "created_at"))
			.single();
		return new StudentNumberFormatView(f.id(), f.campusId(), f.prefix(), f.includeYear(), f.seqWidth(), f.checkDigit(), f.resetPolicy().name(),
				f.active(), next, created);
	}

	private static final String FORMAT_SELECT = """
			select id, school_id, campus_id, prefix, include_year, seq_width, check_digit, reset_policy, is_active
			from student_number_formats""";

	private static StudentNumberFormat format(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new StudentNumberFormat(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "campus_id"), rs.getString("prefix"),
				rs.getBoolean("include_year"), rs.getInt("seq_width"), rs.getBoolean("check_digit"),
				ResetPolicy.valueOf(rs.getString("reset_policy")), rs.getBoolean("is_active"));
	}

	private record Candidate(UUID enrollmentId, UUID studentId, UUID campusId, LocalDate admissionOn, Instant createdAt,
			String displayName) {
	}

	// --- the API's records ----------------------------------------------------------------------

	public record CreateStudentNumberFormat(@Schema(description = "Letters and digits, at most 12; upper-cased") String prefix,
			@Schema(description = "Two-digit admission year in the number (default true)") Boolean includeYear,
			@Schema(description = "Digits of the sequence, 3 to 9 (default 5)") Integer seqWidth,
			@Schema(description = "A Luhn check digit after the sequence (default true)") Boolean checkDigit,
			@Schema(description = "NEVER (default) or YEARLY (a new sequence each admission year; needs includeYear)") String resetPolicy,
			@Schema(description = "A campus-specific format; empty: the whole school") UUID campusId) {
	}

	public record StudentNumberFormatView(@NotNull UUID id, UUID campusId, @NotNull String prefix, @NotNull boolean includeYear,
			@NotNull int seqWidth, @NotNull boolean checkDigit, @NotNull String resetPolicy, @NotNull boolean active,
			@Schema(description = "The number the next admission of this year would get (an active format only)") String nextNumber,
			@NotNull Instant createdAt) {
	}

	public record StudentNumberFormatPreview(@NotNull int year, @NotNull List<String> examples) {
	}

	public record StudentNumberGenerationRequest(@Schema(description = "true (the default) lists what would happen and changes nothing") Boolean dryRun,
			@Schema(description = "A run needs the count the dry run showed (409 student_number.generation_changed when it moved)") Integer expectedCount) {
	}

	public record StudentNumberGenerationItem(@NotNull UUID studentId, @NotNull String displayName, @NotNull String number) {
	}

	public record StudentNumberGenerationResult(@NotNull boolean dryRun,
			@Schema(description = "Students without a number that a format covers") @NotNull int total,
			@Schema(description = "How many this call numbers (at most 5000; call again for the rest)") @NotNull int batch,
			@Schema(description = "Students without a number whose campus has no format") @NotNull int withoutFormat, String first,
			String last,
			@Schema(description = "The order, with the number each would get (the first 200)") @NotNull List<StudentNumberGenerationItem> order,
			@NotNull boolean orderTruncated) {
	}

}

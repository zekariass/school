package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.Period;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.curriculum.CurriculumCatalog;
import com.nemaz.school.guardians.LinkedChildren;
import com.nemaz.school.guardians.LinkedChildren.ChildBasics;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.identity.UserDirectory;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerCreateRequest;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerKind;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerList;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerUpdateRequest;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutoring.application.LearnerModels.LevelRef;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The learners of a booking adult (M44, docs/Tutor_Marketplace.md 4.2). Rules every change keeps:
 * <ul>
 * <li><b>Who:</b> a verified adult ({@link AdultConfirmation}, the directory's rule) in a country where {@code tutoring.enabled} is
 * on. A student's or managed account is 404 {@code tutoring.not_found} first, whatever the setting (a child learns nothing about the
 * marketplace); any other account that is not a verified adult is 403 {@code tutoring.not_available}; the marketplace off is 403
 * {@code tutoring.disabled}. Everything is the caller's own: another adult's learner is 404 {@code tutoring.learner_not_found}.</li>
 * <li><b>A linked child is read, never copied:</b> a LINKED learner holds the child's id only; the first name, the grade and the age
 * come from {@link LinkedChildren} on every read and use, which asks for an ACTIVE, not custody-restricted guardian link each time.
 * A learner whose link ended is not listed and cannot be read, updated or used; the row is kept (the link may be restored) and goes
 * only with the owner's erasure or the child's.</li>
 * <li><b>An added child</b> ({@code OWN}) is a first name of at most 40 characters ({@link PlainText}), the month and year of birth
 * (not in the future) and, optionally, a grade level offered in the adult's country ({@link CurriculumCatalog}). No surname, photo,
 * school, phone number or document exists anywhere in the model.</li>
 * <li><b>Delete</b> is refused while the learner is part of a lesson that has not happened ({@link LearnerBookings}).</li>
 * <li>Audit rows carry ids and the kind only, never a name. A learner never becomes a {@code student_profiles} row.</li>
 * </ul>
 */
@Service
@Transactional
public class LearnerService {

	/** The most learners one adult may hold. */
	public static final int MAX_LEARNERS = 10;

	private static final int NAME_MAX = 40;

	private static final int PER_HOUR = 600;

	private static final int WRITES_PER_HOUR = 60;

	private final JdbcClient jdbc;

	private final AdultConfirmation adults;

	private final UserDirectory users;

	private final CountryResolver countries;

	private final SettingsService settings;

	private final LinkedChildren children;

	private final CurriculumCatalog catalog;

	private final LearnerBookings bookings;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	LearnerService(JdbcClient jdbc, AdultConfirmation adults, UserDirectory users, CountryResolver countries, SettingsService settings, LinkedChildren children,
			CurriculumCatalog catalog, LearnerBookings bookings, RateLimiter limiter, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.adults = adults;
		this.users = users;
		this.countries = countries;
		this.settings = settings;
		this.children = children;
		this.catalog = catalog;
		this.bookings = bookings;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	// --- who ---------------------------------------------------------------------------------------

	/** The caller's country (home country, else the platform default) after the three checks above. */
	private String requireAdult(CurrentUser user, boolean write) {
		UUID id = user.userId();
		if (this.adults.isChildAccount(id)) {
			throw ApiException.notFound("tutoring.not_found");
		}
		String home = Optional.ofNullable(this.users.preferences(List.of(id)).get(id)).map(UserDirectory.UserPreferences::homeCountryCode).orElse(null);
		String country = this.countries.forUser(home).code();
		if (!this.settings.getBoolean("tutoring.enabled", SettingScope.country(country))) {
			throw ApiException.forbidden("tutoring.disabled");
		}
		if (!this.adults.isVerifiedAdult(id)) {
			throw ApiException.forbidden("tutoring.not_available");
		}
		// reads and writes have their own counters: a screen that reloads often must not use up the person's writes
		this.limiter.consume(write ? "tutoring-learner-write" : "tutoring-learner-read", id.toString(), write ? WRITES_PER_HOUR : PER_HOUR, Duration.ofHours(1),
				"tutoring.rate_limited", RateLimiter.FailureMode.CLOSED);
		return country;
	}

	// --- reading -----------------------------------------------------------------------------------

	private record Row(UUID id, LearnerKind kind, UUID studentId, String firstName, Integer birthYear, Integer birthMonth, UUID gradeLevelId) {
	}

	private static final String COLUMNS = "id, kind, student_id, first_name, birth_year, birth_month, grade_level_id";

	private static Row row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Row(Rows.uuid(rs, "id"), LearnerKind.valueOf(rs.getString("kind")), Rows.uuid(rs, "student_id"), rs.getString("first_name"),
				Rows.integer(rs, "birth_year"), Rows.integer(rs, "birth_month"), Rows.uuid(rs, "grade_level_id"));
	}

	@Transactional(readOnly = true)
	public LearnerList list(CurrentUser user) {
		requireAdult(user, false);
		List<Row> rows = this.jdbc.sql("select " + COLUMNS + " from tutoring_learners where owner_user_id = :o order by created_at, id")
			.param("o", user.userId())
			.query(LearnerService::row)
			.list();
		List<LearnerView> views = new ArrayList<>();
		for (Row row : rows) {
			view(user.userId(), row).ifPresent(views::add);
		}
		return new LearnerList(views);
	}

	@Transactional(readOnly = true)
	public LearnerView get(CurrentUser user, UUID learnerId) {
		requireAdult(user, false);
		return view(user.userId(), own(user.userId(), learnerId, false)).orElseThrow(() -> ApiException.notFound("tutoring.learner_not_found"));
	}

	private Row own(UUID owner, UUID learnerId, boolean lock) {
		return this.jdbc.sql("select " + COLUMNS + " from tutoring_learners where id = :id and owner_user_id = :o" + (lock ? " for update" : ""))
			.param("id", learnerId)
			.param("o", owner)
			.query(LearnerService::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutoring.learner_not_found"));
	}

	/**
	 * M46: one of {@code owner}'s learners as it may be used now (a booking, a join, a tutor's view of their own lesson): read through the
	 * live sources, so a linked child whose link does not allow booking now is empty, like an unknown id or another adult's learner. No rate
	 * limit and no switch: the caller has its own.
	 */
	@Transactional(readOnly = true)
	public Optional<LearnerView> usable(UUID owner, UUID learnerId) {
		if (owner == null || learnerId == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("select " + COLUMNS + " from tutoring_learners where id = :id and owner_user_id = :o")
			.param("id", learnerId)
			.param("o", owner)
			.query(LearnerService::row)
			.optional()
			.flatMap((row) -> view(owner, row));
	}

	/** The view of a learner, read through the live sources; empty for a linked child whose link is not active now. */
	private Optional<LearnerView> view(UUID owner, Row row) {
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC);
		switch (row.kind()) {
			case SELF: {
				String name = Optional.ofNullable(this.users.profiles(List.of(owner)).get(owner)).map(UserDirectory.UserProfileView::givenName).orElse("");
				return Optional.of(new LearnerView(row.id(), LearnerKind.SELF, name, null, false, null, null, null, null, null));
			}
			case LINKED: {
				Optional<ChildBasics> basics = this.children.basics(owner, row.studentId());
				// the age and the minor flag are computed by the guardians module from the full date of birth (no known birth: a child)
				return basics.map((b) -> new LearnerView(row.id(), LearnerKind.LINKED, b.givenName(), b.ageYears(), b.minor(), null, null, null, b.gradeName(),
						b.studentId()));
			}
			default: {
				int age = ageYears(YearMonth.of(row.birthYear(), row.birthMonth()), today);
				LevelRef level = null;
				if (row.gradeLevelId() != null) {
					CurriculumCatalog.LevelOption l = this.catalog.levels(List.of(row.gradeLevelId())).get(row.gradeLevelId());
					level = (l == null) ? null : new LevelRef(l.id(), l.code(), l.name(), l.sequence());
				}
				return Optional.of(new LearnerView(row.id(), LearnerKind.OWN, row.firstName(), age, age < 18, row.birthYear(), row.birthMonth(), level, null, null));
			}
		}
	}

	/**
	 * Completed years of a child known by month of birth only: the birthday counts as reached only once the birth month is over (the day
	 * is unknown, so the child is taken to be the younger one, which keeps a child a child for the whole month of the 18th birthday).
	 */
	static int ageYears(YearMonth birth, LocalDate today) {
		return Math.max(0, Period.between(birth.plusMonths(1).atDay(1), today).getYears());
	}

	// --- creating ----------------------------------------------------------------------------------

	public LearnerView create(CurrentUser user, LearnerCreateRequest r) {
		String country = requireAdult(user, true);
		UUID owner = user.userId();
		// one adult's learners change one at a time, so the limit and the uniqueness cannot be passed by two calls together
		this.jdbc.sql("select id from users where id = :id for update").param("id", owner).query(UUID.class).optional();
		long count = this.jdbc.sql("select count(*) from tutoring_learners where owner_user_id = :o").param("o", owner).query(Long.class).single();
		if (count >= MAX_LEARNERS) {
			throw ApiException.conflict("tutoring.learner_limit");
		}
		UUID id = Ids.newId();
		switch (r.kind()) {
			case SELF -> {
				if (r.studentId() != null || r.firstName() != null || r.birthYear() != null || r.birthMonth() != null || r.gradeLevelId() != null) {
					throw ApiException.badRequest("tutoring.learner_invalid");
				}
				requireNone("select exists (select 1 from tutoring_learners where owner_user_id = :o and kind = 'SELF')", owner, null);
				insert(id, owner, "SELF", null, null, null, null, null);
			}
			case LINKED -> {
				if (r.studentId() == null || r.firstName() != null || r.birthYear() != null || r.birthMonth() != null || r.gradeLevelId() != null) {
					throw ApiException.badRequest("tutoring.learner_invalid");
				}
				// the live link: anything but an active, not custody-restricted link is the same 404 as an unknown child
				if (this.children.basics(owner, r.studentId()).isEmpty()) {
					throw ApiException.notFound("tutoring.learner_not_found");
				}
				requireNone("select exists (select 1 from tutoring_learners where owner_user_id = :o and kind = 'LINKED' and student_id = :s)", owner, r.studentId());
				insert(id, owner, "LINKED", r.studentId(), null, null, null, null);
			}
			case OWN -> {
				if (r.studentId() != null || r.firstName() == null || r.birthYear() == null || r.birthMonth() == null) {
					throw ApiException.badRequest("tutoring.learner_invalid");
				}
				String name = name(r.firstName());
				YearMonth birth = birth(r.birthYear(), r.birthMonth());
				UUID level = (r.gradeLevelId() == null) ? null : offeredLevel(r.gradeLevelId(), country);
				requireNoTwin(owner, name, birth, null);
				insert(id, owner, "OWN", null, name, birth.getYear(), birth.getMonthValue(), level);
			}
		}
		this.audit.record(AuditEntry.of("tutoring.learner.create", AuditOutcome.SUCCESS).target("tutoring_learner", id).metadata("kind", r.kind().name()));
		LearnerView created = view(owner, own(owner, id, false)).orElseThrow();
		if (r.kind() == LearnerKind.LINKED) {
			// the answer is stored by the idempotency store for 24 hours: a linked child's name, grade and age are not (GET reads them live)
			return new LearnerView(created.id(), LearnerKind.LINKED, null, null, created.minor(), null, null, null, null, created.studentId());
		}
		return created;
	}

	/** The same first name and month of birth twice for one adult is the same learner added again (a retry): 409. */
	private void requireNoTwin(UUID owner, String name, YearMonth birth, UUID except) {
		boolean twin = this.jdbc.sql("""
				select exists (select 1 from tutoring_learners where owner_user_id = :o and kind = 'OWN' and lower(first_name) = lower(:n)
				                and birth_year = :y and birth_month = :m and (cast(:except as uuid) is null or id <> :except))""")
			.param("o", owner)
			.param("n", name)
			.param("y", birth.getYear())
			.param("m", birth.getMonthValue())
			.param("except", except)
			.query(Boolean.class)
			.single();
		if (twin) {
			throw ApiException.conflict("tutoring.learner_exists");
		}
	}

	private void requireNone(String sql, UUID owner, UUID student) {
		var statement = this.jdbc.sql(sql).param("o", owner);
		if (student != null) {
			statement = statement.param("s", student);
		}
		if (statement.query(Boolean.class).single()) {
			throw ApiException.conflict("tutoring.learner_exists");
		}
	}

	private void insert(UUID id, UUID owner, String kind, UUID student, String name, Integer year, Integer month, UUID level) {
		this.jdbc.sql("""
				insert into tutoring_learners (id, owner_user_id, kind, student_id, first_name, birth_year, birth_month, grade_level_id)
				values (:id, :o, :k, :s, :n, :y, :m, :g)""")
			.param("id", id)
			.param("o", owner)
			.param("k", kind)
			.param("s", student)
			.param("n", name)
			.param("y", year)
			.param("m", month)
			.param("g", level)
			.update();
	}

	// --- changing and deleting ---------------------------------------------------------------------

	public LearnerView update(CurrentUser user, UUID learnerId, LearnerUpdateRequest r) {
		String country = requireAdult(user, true);
		Row row = own(user.userId(), learnerId, true);
		if (row.kind() != LearnerKind.OWN) {
			throw ApiException.badRequest("tutoring.learner_not_editable");
		}
		String name = (r.firstName() != null) ? name(r.firstName()) : row.firstName();
		int year = (r.birthYear() != null) ? r.birthYear() : row.birthYear();
		int month = (r.birthMonth() != null) ? r.birthMonth() : row.birthMonth();
		YearMonth birth = birth(year, month);
		requireNoTwin(user.userId(), name, birth, learnerId);
		UUID level = row.gradeLevelId();
		if (Boolean.TRUE.equals(r.clearGradeLevel())) {
			if (r.gradeLevelId() != null) {
				throw ApiException.badRequest("tutoring.learner_invalid");
			}
			level = null;
		}
		else if (r.gradeLevelId() != null) {
			level = r.gradeLevelId().equals(row.gradeLevelId()) ? level : offeredLevel(r.gradeLevelId(), country);
		}
		this.jdbc.sql("""
				update tutoring_learners set first_name = :n, birth_year = :y, birth_month = :m, grade_level_id = :g, updated_at = :now, version = version + 1
				 where id = :id""")
			.param("n", name)
			.param("y", birth.getYear())
			.param("m", birth.getMonthValue())
			.param("g", level)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", learnerId)
			.update();
		this.audit.record(AuditEntry.of("tutoring.learner.update", AuditOutcome.SUCCESS).target("tutoring_learner", learnerId));
		return view(user.userId(), own(user.userId(), learnerId, false)).orElseThrow();
	}

	public void delete(CurrentUser user, UUID learnerId) {
		requireAdult(user, true);
		Row row = own(user.userId(), learnerId, true);
		if (this.bookings.hasFutureBookings(row.id()) || hasLiveHomeRequest(row.id())) {
			throw ApiException.conflict("tutoring.learner_has_bookings");
		}
		this.jdbc.sql("delete from tutoring_learners where id = :id").param("id", learnerId).update();
		this.audit.record(AuditEntry.of("tutoring.learner.delete", AuditOutcome.SUCCESS).target("tutoring_learner", learnerId).metadata("kind", row.kind().name()));
	}

	/** A home tutorial request (M48) that is still going on (asked, proposed or accepted) keeps its learner. */
	private boolean hasLiveHomeRequest(UUID learnerId) {
		return this.jdbc.sql("select exists (select 1 from tutoring_home_requests where learner_id = :l and status in ('REQUESTED', 'PROPOSED', 'ACCEPTED'))")
			.param("l", learnerId)
			.query(Boolean.class)
			.single();
	}

	// --- validation --------------------------------------------------------------------------------

	private static String name(String raw) {
		String name = PlainText.clean(raw);
		if (name.isEmpty() || PlainText.length(name) > NAME_MAX) {
			throw ApiException.badRequest("tutoring.learner_invalid");
		}
		return name;
	}

	/** A month of birth that is not in the future and not more than 110 years ago. */
	private YearMonth birth(int year, int month) {
		YearMonth now = YearMonth.from(LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC));
		YearMonth birth;
		try {
			birth = YearMonth.of(year, month);
		}
		catch (java.time.DateTimeException ex) {
			throw ApiException.badRequest("tutoring.learner_invalid");
		}
		if (birth.isAfter(now) || birth.isBefore(now.minusYears(110))) {
			throw ApiException.badRequest("tutoring.learner_invalid");
		}
		return birth;
	}

	private UUID offeredLevel(UUID levelId, String country) {
		return this.catalog.offeredLevel(levelId, country).map(CurriculumCatalog.LevelOption::id).orElseThrow(() -> ApiException.badRequest("tutoring.learner_invalid"));
	}

}

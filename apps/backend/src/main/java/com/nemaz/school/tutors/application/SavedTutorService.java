package com.nemaz.school.tutors.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutors.application.TutorDirectoryAccess.Audience;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryCard;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tutors a family saved (the heart on a card; M44, {@code /tutoring/saved-tutors}). The audience is the directory's
 * ({@link TutorDirectoryAccess#requireBrowser}: a verified adult of the tutor's country, a student is 404); a tutor can be saved only
 * while visible ({@link TutorDirectoryAccess#VISIBLE}, 404 {@code tutor.directory_not_found} otherwise); the list shows only the
 * tutors who are visible <b>now</b>: one who stops being visible (verification, listing, subscription, account) drops out and the row
 * is kept, so the heart is back when the tutor returns. A person saves at most {@link #MAX_SAVED} tutors. Saving is the person's own
 * list: no tutor learns who saved them, and nothing about the tutor but what the directory shows is returned.
 */
@Service
@Transactional
public class SavedTutorService {

	/** The most tutors one person may keep. */
	public static final int MAX_SAVED = 200;

	private static final int PER_HOUR = 300;

	private final JdbcClient jdbc;

	private final TutorDirectoryAccess access;

	private final TutorDirectoryService directory;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	SavedTutorService(JdbcClient jdbc, TutorDirectoryAccess access, TutorDirectoryService directory, RateLimiter limiter, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.directory = directory;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	/** Saving is browsing: a verified adult of the tutor's country. */
	private Audience audience(CurrentUser user) {
		Audience audience = this.access.requireBrowser(user);
		limit(user);
		return audience;
	}

	/** Reading and removing what one saved belongs to the owner and does not need verification (a student has none). */
	private Audience owner(CurrentUser user, boolean directoryMustBeOn) {
		Audience audience = this.access.requireOwner(user, directoryMustBeOn);
		limit(user);
		return audience;
	}

	private void limit(CurrentUser user) {
		this.limiter.consume("tutor-saved", user.userId().toString(), PER_HOUR, Duration.ofHours(1), TutorDirectoryService.RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	/** Saves a visible tutor (idempotent). */
	public void save(CurrentUser user, UUID tutorId) {
		Audience audience = audience(user);
		boolean visible = this.jdbc.sql("""
				select exists (select 1 from tutor_profiles p join users u on u.id = p.user_id
				                where p.user_id = :id and p.country_code = :country and\s""" + TutorDirectoryAccess.VISIBLE + ")")
			.param("id", tutorId)
			.param("country", audience.countryCode())
			.param("listingNow", this.access.now())
			.query(Boolean.class)
			.single();
		if (!visible) {
			throw ApiException.notFound("tutor.directory_not_found");
		}
		// one person's saves change one at a time, so the limit cannot be passed by two calls together
		this.jdbc.sql("select id from users where id = :id for update").param("id", user.userId()).query(UUID.class).optional();
		boolean already = this.jdbc.sql("select exists (select 1 from tutor_saves where user_id = :u and tutor_id = :t)")
			.param("u", user.userId())
			.param("t", tutorId)
			.query(Boolean.class)
			.single();
		if (already) {
			return;
		}
		long saved = this.jdbc.sql("select count(*) from tutor_saves where user_id = :u").param("u", user.userId()).query(Long.class).single();
		if (saved >= MAX_SAVED) {
			throw ApiException.conflict("tutoring.saved_limit");
		}
		this.jdbc.sql("insert into tutor_saves (user_id, tutor_id, created_at) values (:u, :t, :now)")
			.param("u", user.userId())
			.param("t", tutorId)
			.param("now", Timestamp.from(this.clock.instant()))
			.update();
		this.audit.record(AuditEntry.of("tutoring.saved_tutor.save", AuditOutcome.SUCCESS).target("tutor", tutorId));
	}

	/** Removes a saved tutor (idempotent; works for a tutor who is no longer visible). */
	public void unsave(CurrentUser user, UUID tutorId) {
		owner(user, false);
		int removed = this.jdbc.sql("delete from tutor_saves where user_id = :u and tutor_id = :t").param("u", user.userId()).param("t", tutorId).update();
		if (removed > 0) {
			this.audit.record(AuditEntry.of("tutoring.saved_tutor.unsave", AuditOutcome.SUCCESS).target("tutor", tutorId));
		}
	}

	/** The saved tutors that are visible now, most recently saved first, as directory cards. Keyset paging, no total. */
	@Transactional(readOnly = true)
	public CursorPage<DirectoryCard> list(CurrentUser user, String cursor, Integer limit) {
		Audience audience = owner(user, true);
		int size = (limit == null) ? TutorDirectoryService.MAX_PAGE : Math.max(1, Math.min(TutorDirectoryService.MAX_PAGE, limit));
		List<String> position = (cursor != null) ? Cursors.decode(cursor, 2) : null;
		var sql = this.jdbc.sql("select " + TutorDirectoryService.CARD_COLUMNS + """
				, 0 as relevance, floor(extract(epoch from p.last_active_at) / 604800)::bigint as act, '' as tie, sv.created_at as saved_at
				  from tutor_saves sv join tutor_profiles p on p.user_id = sv.tutor_id join users u on u.id = p.user_id
				 where sv.user_id = :u and p.country_code = :country and\s""" + TutorDirectoryAccess.VISIBLE
				+ ((position != null) ? " and (sv.created_at, sv.tutor_id) < (cast(:at as timestamptz), cast(:id as uuid))" : "")
				+ " order by sv.created_at desc, sv.tutor_id desc limit :n")
			.param("u", user.userId())
			.param("country", audience.countryCode())
			.param("listingNow", this.access.now())
			.param("n", size + 1);
		if (position != null) {
			try {
				sql = sql.param("at", Timestamp.from(Instant.parse(position.get(0)))).param("id", UUID.fromString(position.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		record Saved(TutorDirectoryService.CardRow row, Instant savedAt) {
		}
		List<Saved> rows = sql.query((rs, i) -> new Saved(TutorDirectoryService.cardRow(rs, i), rs.getTimestamp("saved_at").toInstant())).list();
		boolean more = rows.size() > size;
		List<Saved> page = more ? rows.subList(0, size) : rows;
		List<DirectoryCard> cards = this.directory.cards(page.stream().map(Saved::row).toList(), audience.countryCode(), user.userId());
		String next = null;
		if (more) {
			Saved last = page.getLast();
			next = Cursors.encode(last.savedAt().toString(), last.row().id().toString());
		}
		return new CursorPage<>(cards, next);
	}

}

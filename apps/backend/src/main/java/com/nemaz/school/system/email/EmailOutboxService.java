package com.nemaz.school.system.email;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.Masking;
import com.nemaz.school.common.tx.AfterCommit;
import com.nemaz.school.system.EmailComposer;
import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailOutbox;
import com.nemaz.school.system.EmailResult;
import com.nemaz.school.system.EmailSender;
import com.nemaz.school.system.EmailTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The durable e-mail queue ({@code email_outbox}, migration V87_01).
 *
 * <ul>
 * <li><b>enqueue</b> writes a PENDING row in the caller's transaction ({@code on conflict (dedupe_key) do nothing}: idempotent),
 * then after commit one attempt for that row is started on the task executor.</li>
 * <li><b>dispatchDue</b> (the recurring job) first gives up rows older than {@code max-age}, then claims a batch with
 * {@code FOR UPDATE SKIP LOCKED}, moving {@code next_attempt_at} five minutes ahead as a lease (a worker that dies leaves the row
 * due again, two workers never take the same row), sends outside any transaction and writes the outcome: SENT; PENDING again
 * with a back-off (1 min, 5 min, 30 min, 2 h, then 6 h); or DEAD after {@code max-attempts}, a refused address (which is also put
 * on the undeliverable list) or a refused message.</li>
 * <li>A final row keeps no address and no arguments; {@link #purge} deletes it after {@code retention}.</li>
 * </ul>
 * Nothing here is logged but ids, counts and result codes (never an address in full, an argument or a text).
 */
@Service
class EmailOutboxService implements EmailOutbox {

	private static final Logger log = LoggerFactory.getLogger(EmailOutboxService.class);

	private static final Duration LEASE = Duration.ofMinutes(5);

	private static final Duration[] BACKOFF = { Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30),
			Duration.ofHours(2), Duration.ofHours(6) };

	private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final Clock clock;

	private final EmailProperties props;

	private final EmailSuppressions suppressions;

	private final EmailSender sender;

	private final EmailComposer composer;

	private final TaskExecutor executor;

	EmailOutboxService(JdbcClient jdbc, JsonMapper json, Clock clock, EmailProperties props, EmailSuppressions suppressions,
			EmailSender sender, EmailComposer composer, @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
		this.jdbc = jdbc;
		this.json = json;
		this.clock = clock;
		this.props = props;
		this.suppressions = suppressions;
		this.sender = sender;
		this.composer = composer;
		this.executor = executor;
	}

	@Override
	public Queued enqueue(OutboxEmail email) {
		if (email.template().secret()) {
			throw new IllegalArgumentException("A template that holds a secret is never queued: " + email.template());
		}
		if (!this.sender.configured()) {
			return Queued.NOT_CONFIGURED;
		}
		if (EmailAddresses.normalize(email.to()).isEmpty()) {
			return Queued.INVALID;
		}
		// sent as the account holds it; only the undeliverable list compares without case
		String to = email.to().trim();
		if (this.suppressions.contains(to)) {
			return Queued.UNDELIVERABLE;
		}
		Instant now = this.clock.instant().truncatedTo(ChronoUnit.MICROS);
		UUID id = Ids.newId();
		int written = this.jdbc.sql("""
				insert into email_outbox (id, dedupe_key, template, args, locale, user_id, to_address, source_type, source_id,
				                          status, next_attempt_at, expires_at, created_at)
				values (:id, :key, :template, cast(:args as jsonb), :locale, :user, :to, :st, :sid, 'PENDING', :now, :exp, :now)
				on conflict (dedupe_key) do nothing""")
			.param("id", id)
			.param("key", cap(email.dedupeKey(), 200))
			.param("template", email.template().name())
			.param("args", this.json.writeValueAsString(email.args()))
			.param("locale", (email.locale() != null) ? email.locale() : "en")
			.param("user", email.userId())
			.param("to", to)
			.param("st", email.sourceType())
			.param("sid", email.sourceId())
			.param("now", Timestamp.from(now))
			.param("exp", Timestamp.from(now.plus(this.props.outbox().maxAge())))
			.update();
		if (written == 0) {
			return Queued.DUPLICATE;
		}
		AfterCommit.run(() -> this.executor.execute(() -> dispatchOne(id)));
		return Queued.QUEUED;
	}

	@Override
	public int recentCount(UUID userId, EmailTemplate template, int hours) {
		Instant since = this.clock.instant().minus(Duration.ofHours(hours));
		return this.jdbc.sql("select count(*) from email_outbox where user_id = :u and template = :t and created_at > :since")
			.param("u", userId)
			.param("t", template.name())
			.param("since", Timestamp.from(since))
			.query(Integer.class)
			.single();
	}

	@Override
	public boolean undeliverable(String address) {
		return this.suppressions.contains(address);
	}

	// ----------------------------------------------------------------------------- sending

	/** The first attempt of one row, right after the commit that wrote it. A failure is left for the recurring job. */
	void dispatchOne(UUID id) {
		try {
			send(claim(id, 1));
		}
		catch (RuntimeException ex) {
			log.warn("E-mail outbox: first attempt of {} failed ({})", id, ex.getClass().getSimpleName());
		}
	}

	/** Sends the rows that are due; returns how many were attempted. Safe to run on several instances at once. */
	int dispatchDue() {
		expire();
		int attempted = 0;
		List<Claimed> claimed;
		do {
			claimed = claim(null, this.props.outbox().batch());
			send(claimed);
			attempted += claimed.size();
		}
		while (claimed.size() >= this.props.outbox().batch() && attempted < 10 * this.props.outbox().batch());
		return attempted;
	}

	private int expire() {
		Timestamp now = Timestamp.from(this.clock.instant());
		return this.jdbc.sql("""
				update email_outbox set status = 'EXPIRED', to_address = null, args = '[]', last_error = 'expired',
				       finished_at = :now
				where status = 'PENDING' and expires_at <= :now""").param("now", now).update();
	}

	private List<Claimed> claim(UUID id, int limit) {
		Instant now = this.clock.instant().truncatedTo(ChronoUnit.MICROS);
		return this.jdbc.sql("""
				update email_outbox set next_attempt_at = :lease, attempts = attempts + 1
				where id in (select id from email_outbox
				             where status = 'PENDING' and next_attempt_at <= :now and expires_at > :now
				               and (cast(:id as uuid) is null or id = :id)
				             order by next_attempt_at limit :n for update skip locked)
				returning id, template, args::text as args, locale, to_address, attempts""")
			.param("lease", Timestamp.from(now.plus(LEASE)))
			.param("now", Timestamp.from(now))
			.param("id", id)
			.param("n", limit)
			.query((rs, i) -> new Claimed(rs.getObject("id", UUID.class), rs.getString("template"), rs.getString("args"),
					rs.getString("locale"), rs.getString("to_address"), rs.getInt("attempts")))
			.list();
	}

	private void send(List<Claimed> rows) {
		for (Claimed row : rows) {
			EmailResult result;
			try {
				EmailTemplate template = EmailTemplate.valueOf(row.template());
				EmailMessage message = this.composer.compose(template, row.to(), this.json.readValue(row.args(), STRINGS),
						Locale.forLanguageTag(row.locale()));
				result = this.sender.deliver(new EmailMessage(message.to(), message.subject(), message.text(), message.html(),
						row.id().toString()));
			}
			catch (IllegalArgumentException ex) {
				result = EmailResult.rejectedMessage("template_error");
			}
			catch (RuntimeException ex) {
				result = EmailResult.transientFailure("exception_" + ex.getClass().getSimpleName());
			}
			finish(row, result);
		}
	}

	private void finish(Claimed row, EmailResult result) {
		Instant now = this.clock.instant().truncatedTo(ChronoUnit.MICROS);
		switch (result.outcome()) {
			case SENT -> terminal(row.id(), "SENT", null, result.providerMessageId(), now);
			case REJECTED_ADDRESS -> {
				this.suppressions.record(row.to(), EmailSuppressions.Reason.INVALID_ADDRESS, EmailSuppressions.Source.SEND);
				terminal(row.id(), "DEAD", result.detail(), null, now);
				log.info("E-mail outbox: the provider refused the address of {} ({}); it is now undeliverable", row.id(),
						Masking.email(row.to()));
			}
			case REJECTED_MESSAGE -> terminal(row.id(), "DEAD", result.detail(), null, now);
			case TRANSIENT, NOT_CONFIGURED -> {
				if (row.attempts() >= this.props.outbox().maxAttempts()) {
					terminal(row.id(), "DEAD", "max_attempts:" + result.detail(), null, now);
					log.warn("E-mail outbox: {} gave up after {} attempts ({})", row.id(), row.attempts(), result.detail());
				}
				else {
					Duration wait = BACKOFF[Math.min(row.attempts(), BACKOFF.length) - 1];
					this.jdbc.sql("update email_outbox set next_attempt_at = :next, last_error = :err where id = :id")
						.param("next", Timestamp.from(now.plus(wait)))
						.param("err", result.detail())
						.param("id", row.id())
						.update();
				}
			}
		}
	}

	private void terminal(UUID id, String status, String error, String providerMessageId, Instant now) {
		this.jdbc.sql("""
				update email_outbox set status = :status, to_address = null, args = '[]', last_error = :err,
				       provider_message_id = :pm, finished_at = :now
				where id = :id""")
			.param("status", status)
			.param("err", error)
			.param("pm", providerMessageId)
			.param("now", Timestamp.from(now))
			.param("id", id)
			.update();
	}

	/** Deletes final rows past the retention and forgets old suppressions; returns how many rows went. */
	int purge() {
		Instant now = this.clock.instant();
		int rows = this.jdbc.sql("delete from email_outbox where finished_at is not null and finished_at < :t")
			.param("t", Timestamp.from(now.minus(this.props.outbox().retention())))
			.update();
		return rows + this.suppressions.purgeOlderThan(now.minus(this.props.outbox().suppressionRetention()));
	}

	private static String cap(String value, int max) {
		return (value.length() <= max) ? value : value.substring(0, max);
	}

	private record Claimed(UUID id, String template, String args, String locale, String to, int attempts) {

		@Override
		public String toString() {
			return "Claimed[" + this.id + "]";
		}

	}

}

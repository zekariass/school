package com.nemaz.school.classroom.application;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.classroom.Classroom;
import com.nemaz.school.classroom.ClassroomOwnerPolicy;
import com.nemaz.school.classroom.JoinRequest;
import com.nemaz.school.classroom.JoinTicket;
import com.nemaz.school.classroom.SeatAttendance;
import com.nemaz.school.classroom.application.ClassroomStore.Room;
import com.nemaz.school.classroom.application.ClassroomStore.Seat;
import com.nemaz.school.classroom.domain.JoinWindow;
import com.nemaz.school.classroom.domain.PresenceIntervals;
import com.nemaz.school.classroom.domain.PresenceIntervals.Interval;
import com.nemaz.school.classroom.domain.VideoProviderException;
import com.nemaz.school.classroom.domain.VideoRoomProvider;
import com.nemaz.school.classroom.domain.VideoRoomProvider.CreatedRoom;
import com.nemaz.school.classroom.domain.VideoRoomProvider.IssuedParticipant;
import com.nemaz.school.classroom.domain.VideoRoomProvider.ParticipantSpec;
import com.nemaz.school.classroom.domain.VideoRoomProvider.RoomSpec;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.system.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The classroom for owner modules ({@link Classroom}). A join, in this order: the owner's policy says yes, the person is inside the
 * join window, a provider is configured; the room (first join: the provider's meeting is created under the room's row lock) and the
 * seat exist; the provider mints a participant token with an explicit expiry (outside any transaction, never retried); the
 * participant id (never the token) is recorded and audited. If recording fails, the token is revoked at the provider before the
 * error is answered, so no usable token exists that we do not know about.
 */
@Component
public class ClassroomService implements Classroom {

	private static final Logger log = LoggerFactory.getLogger(ClassroomService.class);

	private static final SecureRandom RANDOM = new SecureRandom();

	/** A token is valid from a minute before it is issued (clock differences with the provider). */
	private static final Duration NOT_BEFORE_SKEW = Duration.ofMinutes(1);

	private static final int MAX_NAME_LENGTH = 40;

	private final ClassroomOwners owners;

	private final VideoRoomProviders providers;

	private final ClassroomSettings settings;

	private final ClassroomStore store;

	private final ClassroomUsage usage;

	private final ClassroomProperties props;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final TransactionTemplate tx;

	private final TransactionTemplate ownTx;

	private final Clock clock;

	ClassroomService(ClassroomOwners owners, VideoRoomProviders providers, ClassroomSettings settings, ClassroomStore store,
			ClassroomUsage usage, ClassroomProperties props, RateLimiter limiter, AuditLog audit, TransactionTemplate tx, Clock clock) {
		this.owners = owners;
		this.providers = providers;
		this.settings = settings;
		this.store = store;
		this.usage = usage;
		this.props = props;
		this.limiter = limiter;
		this.audit = audit;
		this.tx = tx;
		this.clock = clock;
		// closeAtProvider may run after another transaction's commit: its write must be a transaction of its own
		this.ownTx = new TransactionTemplate(java.util.Objects.requireNonNull(tx.getTransactionManager()));
		this.ownTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	// ----------------------------------------------------------------------------------------------------------------- join

	@Override
	public JoinTicket join(String ownerType, UUID ownerId, JoinRequest request) {
		requireOwner(ownerType, ownerId);
		String name = validated(request);
		ClassroomOwnerPolicy policy = this.owners.policy(ownerType).orElseThrow(ClassroomService::notFound);
		this.limiter.consume("classroom-join-user", request.subjectUserId().toString(), this.props.joinPerMinute(), Duration.ofMinutes(1),
				"classroom.rate_limited", RateLimiter.FailureMode.CLOSED);
		Instant now = this.clock.instant();
		if (!policy.mayJoin(ownerId, request.subjectUserId(), request.role(), now)) {
			throw notFound();
		}
		switch (JoinWindow.position(now, request.windowStart(), request.windowEnd(), this.settings.joinOpens())) {
			case TOO_EARLY -> throw ApiException.conflict("classroom.join_not_open");
			case TOO_LATE -> throw ApiException.conflict("classroom.join_closed");
			case OPEN -> {
			}
		}
		Room existing = this.store.room(ownerType, ownerId, false).orElse(null);
		if (existing != null && existing.finished()) {
			throw ApiException.conflict("classroom.closed");
		}
		String code = (existing != null) ? existing.provider() : this.settings.provider();
		VideoRoomProvider adapter = this.providers.adapter(code).orElseThrow(ClassroomService::notConfigured);
		// a host-centred room (group sessions) gives learners and observers presets that show them the host only
		boolean hostCentred = policy.hostCentred();
		String preset = this.settings.preset(request.role(), request.mediaFormat(), hostCentred);
		if (preset.isEmpty()) {
			if (!adapter.simulated()) {
				log.error("Classroom join refused: the preset {} is not named (Runbook, classroom)",
						ClassroomSettings.presetKey(request.role(), request.mediaFormat(), hostCentred));
				throw notConfigured();
			}
			preset = "simulated_" + (hostCentred && request.role() != com.nemaz.school.classroom.SeatRole.HOST ? "group_" : "")
					+ request.role().name().toLowerCase(java.util.Locale.ROOT);
		}
		Room room = ensureRoom(ownerType, ownerId, request, adapter, now);
		if (room.finished()) {
			throw ApiException.conflict("classroom.closed");
		}
		if (room.mediaFormat() != request.mediaFormat()) {
			throw ApiException.conflict("classroom.media_mismatch");
		}
		Seat seat = this.tx.execute((status) -> this.store.ensureSeat(room.id(), request.subjectUserId(), request.role(), newSeatRef(),
				now));
		if (seat.revokedAt() != null) {
			throw ApiException.conflict("classroom.seat_revoked");
		}
		if (seat.joins() >= this.props.maxJoinsPerSeat()) {
			throw ApiException.tooManyRequests("classroom.too_many_joins", 3600);
		}
		// the host's seat exists before the tutor joins, so a learner's answer can carry the host's reference
		String hostRef = (request.role() == com.nemaz.school.classroom.SeatRole.HOST) ? seat.seatRef()
				: ((request.hostUserId() == null) ? null : this.tx.execute((status) -> this.store.ensureSeat(room.id(), request.hostUserId(),
						com.nemaz.school.classroom.SeatRole.HOST, newSeatRef(), now)).seatRef());
		Instant expires = JoinWindow.tokenExpiry(request.windowEnd());
		IssuedParticipant issued;
		try {
			issued = adapter.addParticipant(room.meetingId(),
					new ParticipantSpec(seat.seatRef(), preset, name, now.minus(NOT_BEFORE_SKEW), expires));
		}
		catch (VideoProviderException ex) {
			throw failed(ex);
		}
		try {
			this.tx.executeWithoutResult((status) -> {
				// the room first, then the seat: the same order as revokeAll and end
				Room current = this.store.roomById(room.id(), true).orElseThrow();
				Seat locked = this.store.seatForUpdate(seat.id()).orElseThrow();
				if (current.finished()) {
					throw ApiException.conflict("classroom.closed");
				}
				if (locked.revokedAt() != null) {
					throw ApiException.conflict("classroom.seat_revoked");
				}
				this.store.reopen(room.id());
				this.store.recordJoin(seat.id(), issued.participantId(), expires, name, now);
				this.audit.record(AuditEntry.of("classroom.join", AuditOutcome.SUCCESS)
					.target("classroom_room", room.id())
					.metadata("seatId", seat.id())
					.metadata("role", request.role().name())
					.metadata("ownerType", ownerType)
					.metadata("provider", code));
			});
		}
		catch (RuntimeException ex) {
			// the provider holds a token we could not record: take it back before answering
			try {
				adapter.revokeToken(room.meetingId(), issued.participantId(), issued.token());
			}
			catch (VideoProviderException revoke) {
				log.warn("Classroom: an unrecorded participant token could not be revoked ({}); it expires with the lesson", revoke.code());
			}
			throw ex;
		}
		return new JoinTicket(issued.token(), expires, room.id().toString(), code, hostRef);
	}

	/** The owner's room; the first join creates it and the provider's meeting, under the room's row lock. */
	private Room ensureRoom(String ownerType, UUID ownerId, JoinRequest request, VideoRoomProvider adapter, Instant now) {
		try {
			return this.tx.execute((status) -> {
				this.store.insertRoomIfAbsent(ownerType, ownerId, adapter.code(), request.mediaFormat(), now);
				Room room = this.store.room(ownerType, ownerId, true).orElseThrow();
				if (room.meetingId() != null || room.finished()) {
					return room;
				}
				VideoRoomProvider roomAdapter = room.provider().equals(adapter.code()) ? adapter
						: this.providers.adapter(room.provider()).orElseThrow(ClassroomService::notConfigured);
				// one call, never repeated: a meeting that was created although the answer was lost is never used (no participant)
				CreatedRoom created = roomAdapter.createRoom(new RoomSpec(room.id().toString()));
				this.store.setMeeting(room.id(), created.meetingId());
				return this.store.roomById(room.id(), false).orElseThrow();
			});
		}
		catch (VideoProviderException ex) {
			throw failed(ex);
		}
	}

	// ---------------------------------------------------------------------------------------------------------- end, revoke

	@Override
	public void revokeAll(String ownerType, UUID ownerId) {
		finish(ownerType, ownerId, ClassroomStore.REVOKED, "classroom.revoke");
	}

	@Override
	public void end(String ownerType, UUID ownerId) {
		finish(ownerType, ownerId, ClassroomStore.CLOSED, "classroom.end");
	}

	private void finish(String ownerType, UUID ownerId, String status, String action) {
		requireOwner(ownerType, ownerId);
		Instant now = this.clock.instant();
		Room room = this.tx.execute((txStatus) -> {
			Room locked = this.store.room(ownerType, ownerId, true).orElse(null);
			if (locked == null) {
				return null;
			}
			int revoked = ClassroomStore.REVOKED.equals(status) ? this.store.revokeSeats(locked.id(), now) : 0;
			boolean changed = !ClassroomStore.REVOKED.equals(locked.status()) && !status.equals(locked.status());
			if (changed) {
				this.store.close(locked.id(), status, now);
			}
			Room after = this.store.roomById(locked.id(), false).orElseThrow();
			if (changed || revoked > 0) {
				this.usage.recompute(after, false);
				this.audit.record(AuditEntry.of(action, AuditOutcome.SUCCESS)
					.target("classroom_room", locked.id())
					.metadata("ownerType", ownerType)
					.metadata("seatsRevoked", revoked));
			}
			return after;
		});
		if (room != null && room.meetingId() != null && room.providerClosedAt() == null) {
			closeAtProvider(room);
		}
	}

	/** Ends the live session and disables the meeting at the provider; false (retried later) when it cannot be reached. */
	boolean closeAtProvider(Room room) {
		VideoRoomProvider adapter = this.providers.adapter(room.provider()).orElse(null);
		if (adapter == null) {
			log.warn("Classroom: room {} cannot be ended at its provider: the adapter is not configured", room.id());
			return false;
		}
		try {
			adapter.endSession(room.meetingId());
			adapter.disable(room.meetingId());
		}
		catch (VideoProviderException ex) {
			log.warn("Classroom: room {} could not be ended at its provider ({}); retried later", room.id(), ex.code());
			return false;
		}
		this.ownTx.executeWithoutResult((status) -> this.store.providerClosed(room.id(), this.clock.instant()));
		return true;
	}

	// ----------------------------------------------------------------------------------------------------------- attendance

	@Override
	public List<SeatAttendance> attendance(String ownerType, UUID ownerId) {
		requireOwner(ownerType, ownerId);
		Room room = this.store.room(ownerType, ownerId, false).orElse(null);
		if (room == null) {
			return List.of();
		}
		Map<UUID, List<Interval>> intervals = this.usage.intervals(room.id());
		Instant closeAt = (room.closeAt() != null) ? room.closeAt() : this.clock.instant();
		List<SeatAttendance> result = new ArrayList<>();
		for (Seat seat : this.store.seats(room.id())) {
			List<Interval> own = intervals.getOrDefault(seat.id(), List.of());
			result.add(new SeatAttendance(seat.id(), seat.role(), seat.subjectUserId(), !own.isEmpty(),
					PresenceIntervals.seconds(own, closeAt)));
		}
		return List.copyOf(result);
	}

	@Override
	public boolean reconciled(String ownerType, UUID ownerId) {
		requireOwner(ownerType, ownerId);
		return this.store.room(ownerType, ownerId, false).map((room) -> room.reconciledAt() != null).orElse(false);
	}

	// -------------------------------------------------------------------------------------------------------------- helpers

	private static void requireOwner(String ownerType, UUID ownerId) {
		if (ownerType == null || !ClassroomOwners.OWNER_TYPE.matcher(ownerType).matches() || ownerId == null) {
			throw ApiException.badRequest("classroom.invalid_request");
		}
	}

	/** The display name to send, after the request was checked (400 otherwise). */
	private static String validated(JoinRequest request) {
		if (request == null || request.role() == null || request.subjectUserId() == null || request.mediaFormat() == null
				|| request.windowStart() == null || request.windowEnd() == null || !request.windowEnd().isAfter(request.windowStart())
				|| Duration.between(request.windowStart(), request.windowEnd()).compareTo(JoinWindow.MAX_WINDOW) > 0) {
			throw ApiException.badRequest("classroom.invalid_request");
		}
		String name = (request.displayName() != null) ? request.displayName().strip() : "";
		int length = name.codePointCount(0, name.length());
		if (length < 1 || length > MAX_NAME_LENGTH || name.codePoints().anyMatch(ClassroomService::refusedCharacter)) {
			throw ApiException.badRequest("classroom.invalid_request");
		}
		return name;
	}

	/** Control, format (bidirectional overrides, zero-width) and line or paragraph separators are refused in a name. */
	private static boolean refusedCharacter(int codePoint) {
		int type = Character.getType(codePoint);
		return Character.isISOControl(codePoint) || type == Character.FORMAT || type == Character.LINE_SEPARATOR
				|| type == Character.PARAGRAPH_SEPARATOR || type == Character.UNASSIGNED || type == Character.PRIVATE_USE
				|| type == Character.SURROGATE;
	}

	/** 32 random bytes, base64url: the provider's {@code custom_participant_id} (no personal data). */
	private static String newSeatRef() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private static ApiException notFound() {
		return ApiException.notFound("classroom.not_found");
	}

	private static ApiException notConfigured() {
		return ApiException.serviceUnavailable("classroom.unavailable", 300);
	}

	private static ApiException failed(VideoProviderException ex) {
		if (ex.kind() == VideoProviderException.Kind.NOT_CONFIGURED) {
			log.error("Classroom: the video provider is not configured ({})", ex.code());
			return notConfigured();
		}
		return ApiException.serviceUnavailable("classroom.provider_unavailable", 30);
	}

}

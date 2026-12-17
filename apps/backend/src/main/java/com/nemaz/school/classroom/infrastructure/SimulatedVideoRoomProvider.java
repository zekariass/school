package com.nemaz.school.classroom.infrastructure;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.nemaz.school.classroom.domain.VideoProviderException;
import com.nemaz.school.classroom.domain.VideoProviderException.Kind;
import com.nemaz.school.classroom.domain.VideoRoomProvider;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * A video provider that exists only in memory, for local development and the tests. It creates meetings and participants, hands
 * out random tokens, records kicks and disables, answers session reports a test set up, and can simulate an outage.
 * <p>
 * <b>It can never run deployed:</b> the bean exists only in the {@code local} and {@code test} profiles and only with
 * {@code school.classroom.simulated.enabled=true}; {@code DeploymentConfigValidator} refuses that property in every other profile;
 * and the provider registry refuses a {@link #simulated()} adapter outside local and test.
 */
@Component
@Profile({ "local", "test" })
@ConditionalOnBooleanProperty("school.classroom.simulated.enabled")
public class SimulatedVideoRoomProvider implements VideoRoomProvider {

	public static final String CODE = "SIMULATED";

	private static final SecureRandom RANDOM = new SecureRandom();

	/** What the simulated provider knows about one participant. */
	public record Participant(String meetingId, String participantId, String customParticipantId, String presetName,
			java.time.Instant expiresOn) {
	}

	private final Map<String, String> meetings = new ConcurrentHashMap<>();

	private final Map<String, Participant> participants = new ConcurrentHashMap<>();

	private final Map<String, AtomicInteger> kicked = new ConcurrentHashMap<>();

	private final Set<String> disabled = ConcurrentHashMap.newKeySet();

	private final Set<String> revoked = ConcurrentHashMap.newKeySet();

	private final Map<String, ParticipantReport> reports = new ConcurrentHashMap<>();

	private final AtomicReference<String> nextToken = new AtomicReference<>();

	private final AtomicInteger creates = new AtomicInteger();

	private volatile boolean outage;

	@Override
	public String code() {
		return CODE;
	}

	@Override
	public boolean simulated() {
		return true;
	}

	@Override
	public CreatedRoom createRoom(RoomSpec spec) {
		failIfDown();
		String id = "sim-meeting-" + random(12);
		this.meetings.put(id, spec.title());
		this.creates.incrementAndGet();
		return new CreatedRoom(id);
	}

	@Override
	public IssuedParticipant addParticipant(String meetingId, ParticipantSpec spec) {
		failIfDown();
		if (!this.meetings.containsKey(meetingId) || this.disabled.contains(meetingId)) {
			throw new VideoProviderException(Kind.REJECTED, "simulated_meeting_unknown");
		}
		String id = "sim-participant-" + random(12);
		this.participants.put(id, new Participant(meetingId, id, spec.customParticipantId(), spec.presetName(), spec.expiresOn()));
		String injected = this.nextToken.getAndSet(null);
		String token = (injected != null) ? injected : "sim." + random(24) + "." + random(16);
		return new IssuedParticipant(id, token, spec.expiresOn());
	}

	@Override
	public void revokeToken(String meetingId, String participantId, String token) {
		failIfDown();
		this.revoked.add(participantId);
	}

	@Override
	public void endSession(String meetingId) {
		failIfDown();
		this.kicked.computeIfAbsent(meetingId, (k) -> new AtomicInteger()).incrementAndGet();
	}

	@Override
	public void disable(String meetingId) {
		failIfDown();
		this.disabled.add(meetingId);
	}

	@Override
	public Optional<ParticipantReport> sessionParticipant(String sessionId, String participantId) {
		failIfDown();
		return Optional.ofNullable(this.reports.get(sessionId + "|" + participantId));
	}

	// ------------------------------------------------------------------------------------------------------ test controls

	/** The next participant gets this token (a canary for the leak tests). */
	public void nextToken(String token) {
		this.nextToken.set(token);
	}

	/** Every call fails as unavailable while on. */
	public void outage(boolean on) {
		this.outage = on;
	}

	/** The session report of {@code participantId} in {@code sessionId}. */
	public void report(String sessionId, String participantId, ParticipantReport report) {
		this.reports.put(sessionId + "|" + participantId, report);
	}

	public List<Participant> participantsOf(String meetingId) {
		List<Participant> list = new ArrayList<>();
		this.participants.values().stream().filter((p) -> p.meetingId().equals(meetingId)).forEach(list::add);
		return list;
	}

	public boolean kicked(String meetingId) {
		return kicks(meetingId) > 0;
	}

	public int kicks(String meetingId) {
		AtomicInteger count = this.kicked.get(meetingId);
		return (count != null) ? count.get() : 0;
	}

	public boolean disabled(String meetingId) {
		return this.disabled.contains(meetingId);
	}

	public boolean revoked(String participantId) {
		return this.revoked.contains(participantId);
	}

	public int creates() {
		return this.creates.get();
	}

	private void failIfDown() {
		if (this.outage) {
			throw new VideoProviderException(Kind.UNAVAILABLE, "simulated_unavailable");
		}
	}

	private static String random(int bytes) {
		byte[] value = new byte[bytes];
		RANDOM.nextBytes(value);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
	}

	@Override
	public String toString() {
		return "SimulatedVideoRoomProvider";
	}

}

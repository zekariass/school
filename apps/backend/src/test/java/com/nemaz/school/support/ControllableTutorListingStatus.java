package com.nemaz.school.support;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.nemaz.school.tutors.TutorListingStatus;

import org.springframework.context.ApplicationContext;

/**
 * The listing state of the integration tests (M27a): the real answer ({@link TutorListingStatus} of the tutors module: verified,
 * listed and subscribed) unless a test lets a tutor's subscription lapse at once with {@link #lapse} (the lifecycle job has its own
 * tests). A test that lapses a tutor calls {@link #reset()} in an {@code @AfterEach}.
 */
public class ControllableTutorListingStatus implements TutorListingStatus {

	private final ApplicationContext context;

	private final Set<UUID> lapsed = ConcurrentHashMap.newKeySet();

	private volatile TutorListingStatus real;

	public ControllableTutorListingStatus(ApplicationContext context) {
		this.context = context;
	}

	private TutorListingStatus real() {
		if (this.real == null) {
			this.real = this.context.getBeansOfType(TutorListingStatus.class)
				.values()
				.stream()
				.filter((bean) -> !(bean instanceof ControllableTutorListingStatus))
				.findFirst()
				.orElseThrow();
		}
		return this.real;
	}

	@Override
	public boolean isContactable(UUID tutorId) {
		return !this.lapsed.contains(tutorId) && real().isContactable(tutorId);
	}

	@Override
	public Set<UUID> contactable(Collection<UUID> tutorIds) {
		Set<UUID> live = new java.util.HashSet<>(real().contactable(tutorIds));
		live.removeAll(this.lapsed);
		return live;
	}

	/** The tutor's listing subscription lapsed (past the grace): the listing is not live. */
	public void lapse(UUID tutorId) {
		this.lapsed.add(tutorId);
	}

	/** Paid again. */
	public void renew(UUID tutorId) {
		this.lapsed.remove(tutorId);
	}

	public void reset() {
		this.lapsed.clear();
	}

}

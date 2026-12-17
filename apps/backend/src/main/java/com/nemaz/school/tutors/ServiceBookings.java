package com.nemaz.school.tutors;

import java.util.UUID;

/**
 * Implemented by the module that books a tutor's services (M46 bookings): whether a service is referenced by a booking. A referenced
 * service cannot be deleted (409 {@code tutor.service_has_bookings}; the tutor pauses it instead), so a booking always points at the
 * service it was made from while it exists. With no bean nothing is referenced.
 */
public interface ServiceBookings {

	/** Whether any booking (whatever its status) points at the service. */
	boolean referenced(UUID serviceId);

}

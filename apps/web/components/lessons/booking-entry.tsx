"use client";

import type { ComponentProps } from "react";
import { BookingPanel } from "@/components/tutoring/booking-panel";
import { useRouter } from "@/i18n/navigation";
import { bookingHref } from "@/lib/lessons/rules";

/**
 * The booking panel of a tutor's profile with "Continue" wired (M46): it opens the confirm page of the chosen time. The address
 * it goes to holds the tutor's id, the service's id, the start instant and the length, and nothing else. The panel itself
 * keeps deciding when Continue is on (the API's `canBook` and a chosen time).
 */
export function LessonBookingPanel(props: Omit<ComponentProps<typeof BookingPanel>, "onContinue">) {
  const router = useRouter();
  return (
    <BookingPanel
      {...props}
      onContinue={(choice) => router.push(bookingHref({ tutorId: props.tutorId, serviceId: choice.serviceId, startsAt: choice.startsAt, durationMinutes: choice.durationMinutes }))}
    />
  );
}

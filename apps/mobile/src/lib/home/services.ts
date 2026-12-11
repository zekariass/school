/**
 * Which of a tutor's services take part in home tutorials (M48p). A profile lists a tutor's ACTIVE individual services; the HOME
 * ones are asked for with a request (`components/home/request-card.tsx`), the online ones are booked in the booking sheet (M46).
 * The two never share a screen: a HOME service has no time grid, no price to pay and no payment on the platform.
 */
import type { ProfileService } from '@/lib/tutor-directory/types';

const individual = <T extends Pick<ProfileService, 'teachingType'>>(services: readonly T[] | undefined): T[] => (services ?? []).filter((service) => service.teachingType !== 'GROUP');

/** The individual HOME services of a profile that can be asked for (they have an id). */
export function homeServices<T extends Pick<ProfileService, 'teachingType' | 'deliveryMode' | 'id'>>(services: readonly T[] | undefined): T[] {
  return individual(services).filter((service) => service.deliveryMode === 'HOME' && Boolean(service.id));
}

/** The individual ONLINE services of a profile (what the booking sheet offers). A service without a delivery mode counts as online. */
export function onlineServices<T extends Pick<ProfileService, 'teachingType' | 'deliveryMode'>>(services: readonly T[] | undefined): T[] {
  return individual(services).filter((service) => service.deliveryMode !== 'HOME');
}

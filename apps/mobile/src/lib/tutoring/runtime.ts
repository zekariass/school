import type { QueryClient } from '@tanstack/react-query';

import { clearGroupsOff } from '@/lib/groups/availability';
import { clearGroupPayments } from '@/lib/groups/pending';
import { clearLessonPayments } from '@/lib/lessons/pending';
import { queryClient } from '@/lib/query/query-client';

import { TUTORING_ROOT } from './keys';

/** Sign-out and end of the session: learners, saved tutors, free times, lessons, the wallet and the tutor's own services are gone from memory. */
export function clearTutoringMemory(client: QueryClient = queryClient): void {
  void client.cancelQueries({ queryKey: [TUTORING_ROOT] });
  client.removeQueries({ queryKey: [TUTORING_ROOT] });
  clearLessonPayments();
  clearGroupPayments();
  clearGroupsOff();
}

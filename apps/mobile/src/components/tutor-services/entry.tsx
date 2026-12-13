import { useTranslations } from 'use-intl';

import { showsServicesEntry } from '@/lib/tutoring/own';
import { useTutorCapabilities } from '@/lib/tutoring/queries';

import { EntryCard } from '../grading/entry-card';

/** "My tutoring services" on the home screen: only for a tutor with a profile, where the API says the marketplace is on. */
export function TutorServicesEntry({ quiet = false }: { quiet?: boolean }) {
  const t = useTranslations();
  const capabilities = useTutorCapabilities();
  if (capabilities.isError || !showsServicesEntry(capabilities.data)) return null;
  return <EntryCard title={t('mobile.tutorServices.entry.title')} body={t('mobile.tutorServices.entry.body')} icon={{ ios: 'slider.horizontal.3', android: 'tune' }} href="/tutor-services" quiet={quiet} />;
}

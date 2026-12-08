import { useTranslations } from 'use-intl';

import { showsDirectoryEntry } from '@/lib/tutor-directory/model';
import { useDirectoryCapabilities } from '@/lib/tutor-directory/queries';

import { EntryCard } from '../grading/entry-card';

/** "Find a tutor" on a guardian's home screen: only when the API says the directory is on and this person may use it. */
export function TutorDirectoryEntry() {
  const t = useTranslations();
  const capabilities = useDirectoryCapabilities();
  if (capabilities.isError || !showsDirectoryEntry(capabilities.data)) return null;
  return <EntryCard title={t('tutorDirectory.entry.title')} body={t('tutorDirectory.entry.hint')} icon={{ ios: 'magnifyingglass', android: 'search' }} href="/tutor-directory" />;
}

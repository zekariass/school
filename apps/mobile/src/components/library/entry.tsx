import { useTranslations } from 'use-intl';

import { useLibrarySchools } from '@/lib/library/queries';

import { EntryCard } from '../grading/entry-card';

/** The way into the library: shown only when a school of the caller answered that its library is on. */
export function LibraryEntry() {
  const t = useTranslations();
  const { schools } = useLibrarySchools();
  if (schools.length === 0) return null;
  return <EntryCard title={t('mobile.library.entry.title')} body={t('mobile.library.entry.body')} icon={{ ios: 'books.vertical', android: 'library_books' }} href="/library" />;
}

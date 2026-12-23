import { router } from 'expo-router';
import { useTranslations } from 'use-intl';

import { useAnnouncementCapabilities } from '@/lib/announcements/queries';

import { Button, ListRow } from '../ui';

/**
 * "My announcements" of a school, for a teacher or a manager who may compose there (from the capabilities; the API checks
 * again). Nothing is shown to a teacher the school does not allow to announce, or while the answer is not known.
 */
export function SchoolAnnouncementsButton({
  schoolId,
  schoolName,
  asRow = false,
}: {
  schoolId: string;
  schoolName?: string | undefined;
  /** A row of a grouped list (icon tile, chevron) instead of a ghost button. */
  asRow?: boolean;
}) {
  const t = useTranslations();
  const caps = useAnnouncementCapabilities(schoolId);
  if (!caps.data?.canCompose) return null;
  if (asRow) {
    return (
      <ListRow
        icon={{ ios: 'megaphone.fill', android: 'campaign', web: 'campaign' }}
        title={schoolName ? t('mobile.announcements.schoolEntryNamed', { school: schoolName }) : t('mobile.announcements.schoolEntry')}
        onPress={() => router.push({ pathname: '/announcements/mine', params: { schoolId } })}
      />
    );
  }
  return (
    <Button
      variant="ghost"
      label={schoolName ? t('mobile.announcements.schoolEntryNamed', { school: schoolName }) : t('mobile.announcements.schoolEntry')}
      onPress={() => router.push({ pathname: '/announcements/mine', params: { schoolId } })}
    />
  );
}

/** "New announcement" for one class, on the class screen: shown when the capabilities list the class (or the person is a manager). */
export function ClassAnnouncementButton({ schoolId, classId, asRow = false }: { schoolId: string; classId: string; asRow?: boolean }) {
  const t = useTranslations();
  const caps = useAnnouncementCapabilities(schoolId);
  const data = caps.data;
  if (!data?.canCompose || !(data.schoolWide || data.classes.some((cls) => cls.id === classId))) return null;
  if (asRow) {
    return (
      <ListRow
        icon={{ ios: 'megaphone.fill', android: 'campaign', web: 'campaign' }}
        title={t('mobile.announcements.newForClass')}
        onPress={() => router.push({ pathname: '/announcements/compose', params: { schoolId, classId } })}
      />
    );
  }
  return (
    <Button
      variant="secondary"
      label={t('mobile.announcements.newForClass')}
      onPress={() => router.push({ pathname: '/announcements/compose', params: { schoolId, classId } })}
    />
  );
}

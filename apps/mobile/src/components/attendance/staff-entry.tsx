import { router } from 'expo-router';
import { useTranslations } from 'use-intl';

import { Button, ListRow } from '@/components/ui';
import { staffAttendanceSchools } from '@/lib/attendance/staff/access';
import { useMe } from '@/lib/auth/use-me';

/**
 * "Staff attendance" for people who hold a staff-attendance permission at a school (from `GET /me`; the API checks
 * again). Nothing is shown to anybody else, a teacher included: there is no teacher view of colleagues' records.
 * `asRow` draws it as a row of a grouped list (icon tile, the school's name as the hint) instead of a ghost button.
 */
export function StaffAttendanceButton({ asRow = false }: { asRow?: boolean } = {}) {
  const t = useTranslations();
  const me = useMe();
  const schools = staffAttendanceSchools(me.data);
  if (schools.length === 0) return null;
  const single = schools.length === 1 ? schools[0] : undefined;
  const open = () => router.push(single ? { pathname: '/staff-attendance', params: { schoolId: single.schoolId } } : '/staff-attendance');
  if (asRow) {
    return (
      <ListRow
        icon={{ ios: 'person.text.rectangle.fill', android: 'badge', web: 'badge' }}
        title={t('mobile.attendance.staff.entry')}
        hint={single?.schoolName}
        accessibilityLabel={single?.schoolName ? t('mobile.attendance.staff.entryNamed', { school: single.schoolName }) : t('mobile.attendance.staff.entry')}
        onPress={open}
      />
    );
  }
  return (
    <Button
      variant="ghost"
      label={single?.schoolName ? t('mobile.attendance.staff.entryNamed', { school: single.schoolName }) : t('mobile.attendance.staff.entry')}
      onPress={open}
    />
  );
}

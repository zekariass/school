import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Button, Text } from '@/components/ui';
import { useMe } from '@/lib/auth/use-me';
import { staffManagerSchools, staffMemberSchools, studentSchools, type QrSchool } from '@/lib/attendance-qr/access';
import { canScanStaffCards, canScanStaffCode, canScanStudentCards, canShowClassCode, canShowStaffCode } from '@/lib/attendance-qr/methods';
import { useQrMethods } from '@/lib/attendance-qr/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The entry points of the QR check-in. Each one is built from `GET /me` (who the person is at which school) and
 * `GET /attendance/methods` (which methods the school has on): an entry point for a method that is off is not shown, and MANUAL
 * (the roll) is always there. The API checks everything again.
 */

/** In a class (the teacher's quick roll or class screen): "Show class code" and "Scan student cards". */
export function ClassQrButtons({ schoolId, classId, slot, subject }: { schoolId: string; classId: string; slot?: string | undefined; subject?: string | null | undefined }) {
  const t = useTranslations();
  const methods = useQrMethods(schoolId);
  const params = { classId, ...(slot ? { slot } : {}), ...(subject ? { subject } : {}) };
  return (
    <>
      {canShowClassCode(methods) ? (
        <Button variant="secondary" label={t('mobile.attendanceQr.classCode.open')} onPress={() => router.push({ pathname: '/class/[classId]/class-code', params })} />
      ) : null}
      {canScanStudentCards(methods) ? (
        <Button variant="secondary" label={t('mobile.attendanceQr.scanner.open')} onPress={() => router.push({ pathname: '/class/[classId]/scan-cards', params })} />
      ) : null}
    </>
  );
}

/** The student's home: a card that opens the camera to scan the class code. Shown only where a school has the rotating code on. */
export function StudentScanEntry() {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const me = useMe();
  const schools = studentSchools(me.data);
  const methods = useQrMethods(schools[0]?.schoolId);
  if (schools.length === 0 || !methods.rotating) return null;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t('mobile.attendanceQr.checkIn.entryTitle')}
      accessibilityHint={t('mobile.attendanceQr.checkIn.entryBody')}
      onPress={() => router.push({ pathname: '/attendance-qr/scan', params: { as: 'student' } })}
      style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget + 16, padding: spacing[4], borderRadius: radii['2xl'], backgroundColor: colors.accent }}>
      <SymbolView name={{ ios: 'qrcode.viewfinder', android: 'qr_code_scanner', web: 'qr_code_scanner' } as SymbolViewProps['name']} size={32} tintColor={colors.accentForeground} />
      <View style={{ flex: 1 }}>
        <Text variant="heading" style={{ color: colors.accentForeground }}>
          {t('mobile.attendanceQr.checkIn.entryTitle')}
        </Text>
        <Text variant="caption" style={{ color: colors.accentForeground }}>
          {t('mobile.attendanceQr.checkIn.entryBody')}
        </Text>
      </View>
      <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' } as SymbolViewProps['name']} size={18} tintColor={colors.accentForeground} />
    </Pressable>
  );
}

/** Staff: "Scan the staff code" for a teacher or staff member, "Show staff code" and "Scan staff cards" for a staff-attendance manager. */
export function StaffQrButtons() {
  const me = useMe();
  const manager = staffManagerSchools(me.data);
  const member = staffMemberSchools(me.data);
  return (
    <>
      {member.map((school) => (
        <StaffScanButton key={`scan-${school.schoolId}`} school={school} multiple={member.length > 1} />
      ))}
      {manager.map((school) => (
        <ManagerButtons key={`manage-${school.schoolId}`} school={school} multiple={manager.length > 1} />
      ))}
    </>
  );
}

function StaffScanButton({ school, multiple }: { school: QrSchool; multiple: boolean }) {
  const t = useTranslations();
  const methods = useQrMethods(school.schoolId);
  if (!canScanStaffCode(methods)) return null;
  return (
    <Button
      variant="ghost"
      label={multiple && school.schoolName ? t('mobile.attendanceQr.checkIn.staffEntryNamed', { school: school.schoolName }) : t('mobile.attendanceQr.checkIn.staffEntry')}
      onPress={() => router.push({ pathname: '/attendance-qr/scan', params: { as: 'staff' } })}
    />
  );
}

function ManagerButtons({ school, multiple }: { school: QrSchool; multiple: boolean }) {
  const t = useTranslations();
  const methods = useQrMethods(school.schoolId);
  const named = multiple && school.schoolName;
  return (
    <>
      {canShowStaffCode(methods) ? (
        <Button
          variant="ghost"
          label={named ? t('mobile.attendanceQr.staffCode.entryNamed', { school: school.schoolName }) : t('mobile.attendanceQr.staffCode.entry')}
          onPress={() => router.push({ pathname: '/attendance-qr/staff-code', params: { schoolId: school.schoolId } })}
        />
      ) : null}
      {canScanStaffCards(methods) ? (
        <Button
          variant="ghost"
          label={named ? t('mobile.attendanceQr.staffCards.entryNamed', { school: school.schoolName }) : t('mobile.attendanceQr.staffCards.entry')}
          onPress={() => router.push({ pathname: '/attendance-qr/staff-cards', params: { schoolId: school.schoolId } })}
        />
      ) : null}
    </>
  );
}

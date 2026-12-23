import { router } from 'expo-router';
import { useTranslations } from 'use-intl';

import { EntryCard } from '@/components/grading/entry-card';
import { Button, ListRow } from '@/components/ui';
import { useMe } from '@/lib/auth/use-me';
import { staffManagerSchools, staffMemberSchools, studentSchools, type QrSchool } from '@/lib/attendance-qr/access';
import { canScanStaffCards, canScanStaffCode, canScanStudentCards, canShowClassCode, canShowStaffCode } from '@/lib/attendance-qr/methods';
import { useQrMethods } from '@/lib/attendance-qr/queries';

/**
 * The entry points of the QR check-in. Each one is built from `GET /me` (who the person is at which school) and
 * `GET /attendance/methods` (which methods the school has on): an entry point for a method that is off is not shown, and MANUAL
 * (the roll) is always there. The API checks everything again.
 */

/** In a class (the teacher's quick roll or class screen): "Show class code" and "Scan student cards". */
export function ClassQrButtons({
  schoolId,
  classId,
  slot,
  subject,
  asRows = false,
}: {
  schoolId: string;
  classId: string;
  slot?: string | undefined;
  subject?: string | null | undefined;
  /** Rows of a grouped list (icon tile, chevron) instead of secondary buttons. */
  asRows?: boolean;
}) {
  const t = useTranslations();
  const methods = useQrMethods(schoolId);
  const params = { classId, ...(slot ? { slot } : {}), ...(subject ? { subject } : {}) };
  const showCode = () => router.push({ pathname: '/class/[classId]/class-code', params });
  const scanCards = () => router.push({ pathname: '/class/[classId]/scan-cards', params });
  return (
    <>
      {canShowClassCode(methods) ? (
        asRows ? (
          <ListRow icon={{ ios: 'qrcode', android: 'qr_code_2', web: 'qr_code_2' }} title={t('mobile.attendanceQr.classCode.open')} onPress={showCode} />
        ) : (
          <Button variant="secondary" label={t('mobile.attendanceQr.classCode.open')} onPress={showCode} />
        )
      ) : null}
      {canScanStudentCards(methods) ? (
        asRows ? (
          <ListRow icon={{ ios: 'qrcode.viewfinder', android: 'qr_code_scanner', web: 'qr_code_scanner' }} title={t('mobile.attendanceQr.scanner.open')} onPress={scanCards} />
        ) : (
          <Button variant="secondary" label={t('mobile.attendanceQr.scanner.open')} onPress={scanCards} />
        )
      ) : null}
    </>
  );
}

/** The student's home: a card that opens the camera to scan the class code. Shown only where a school has the rotating code on. */
export function StudentScanEntry() {
  const t = useTranslations();
  const me = useMe();
  const schools = studentSchools(me.data);
  const methods = useQrMethods(schools[0]?.schoolId);
  if (schools.length === 0 || !methods.rotating) return null;
  return (
    <EntryCard
      highlight
      title={t('mobile.attendanceQr.checkIn.entryTitle')}
      body={t('mobile.attendanceQr.checkIn.entryBody')}
      icon={{ ios: 'qrcode.viewfinder', android: 'qr_code_scanner' }}
      href={{ pathname: '/attendance-qr/scan', params: { as: 'student' } }}
    />
  );
}

/** Staff: "Scan the staff code" for a teacher or staff member, "Show staff code" and "Scan staff cards" for a staff-attendance manager. */
export function StaffQrButtons({ asRows = false }: { asRows?: boolean } = {}) {
  const me = useMe();
  const manager = staffManagerSchools(me.data);
  const member = staffMemberSchools(me.data);
  return (
    <>
      {member.map((school) => (
        <StaffScanButton key={`scan-${school.schoolId}`} school={school} multiple={member.length > 1} asRow={asRows} />
      ))}
      {manager.map((school) => (
        <ManagerButtons key={`manage-${school.schoolId}`} school={school} multiple={manager.length > 1} asRow={asRows} />
      ))}
    </>
  );
}

function StaffScanButton({ school, multiple, asRow }: { school: QrSchool; multiple: boolean; asRow: boolean }) {
  const t = useTranslations();
  const methods = useQrMethods(school.schoolId);
  if (!canScanStaffCode(methods)) return null;
  const label = multiple && school.schoolName ? t('mobile.attendanceQr.checkIn.staffEntryNamed', { school: school.schoolName }) : t('mobile.attendanceQr.checkIn.staffEntry');
  if (asRow) {
    return (
      <ListRow
        icon={{ ios: 'qrcode.viewfinder', android: 'qr_code_scanner', web: 'qr_code_scanner' }}
        title={label}
        onPress={() => router.push({ pathname: '/attendance-qr/scan', params: { as: 'staff' } })}
      />
    );
  }
  return (
    <Button
      variant="ghost"
      label={multiple && school.schoolName ? t('mobile.attendanceQr.checkIn.staffEntryNamed', { school: school.schoolName }) : t('mobile.attendanceQr.checkIn.staffEntry')}
      onPress={() => router.push({ pathname: '/attendance-qr/scan', params: { as: 'staff' } })}
    />
  );
}

function ManagerButtons({ school, multiple, asRow }: { school: QrSchool; multiple: boolean; asRow: boolean }) {
  const t = useTranslations();
  const methods = useQrMethods(school.schoolId);
  const named = multiple && school.schoolName;
  if (asRow) {
    return (
      <>
        {canShowStaffCode(methods) ? (
          <ListRow
            icon={{ ios: 'qrcode', android: 'qr_code_2', web: 'qr_code_2' }}
            title={named ? t('mobile.attendanceQr.staffCode.entryNamed', { school: school.schoolName }) : t('mobile.attendanceQr.staffCode.entry')}
            onPress={() => router.push({ pathname: '/attendance-qr/staff-code', params: { schoolId: school.schoolId } })}
          />
        ) : null}
        {canScanStaffCards(methods) ? (
          <ListRow
            icon={{ ios: 'person.text.rectangle.fill', android: 'badge', web: 'badge' }}
            title={named ? t('mobile.attendanceQr.staffCards.entryNamed', { school: school.schoolName }) : t('mobile.attendanceQr.staffCards.entry')}
            onPress={() => router.push({ pathname: '/attendance-qr/staff-cards', params: { schoolId: school.schoolId } })}
          />
        ) : null}
      </>
    );
  }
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

import { useLocalSearchParams } from 'expo-router';

import { CertificateScreen } from '@/components/certificates/certificate-screen';

/** A badge certificate of one student: ids only in the route; the name and the badge come from the API and stay in memory. */
export default function CertificateRoute() {
  const { schoolId, studentId, badgeId } = useLocalSearchParams<{ schoolId: string; studentId: string; badgeId: string }>();
  return <CertificateScreen schoolId={schoolId!} studentId={studentId!} badgeId={badgeId!} />;
}

import { useLocalSearchParams } from 'expo-router';

import { ClassCertificatesScreen } from '@/components/certificates/class-certificates-screen';

/** A teacher prints the certificates of one badge for a class. Only the class id is in the route. */
export default function ClassCertificates() {
  const { classId } = useLocalSearchParams<{ classId: string }>();
  return <ClassCertificatesScreen classId={classId!} />;
}

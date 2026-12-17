import { useLocalSearchParams } from 'expo-router';

import { TutorSectionDetail } from '@/components/groups/tutor-section-detail';
import { NothingHere } from '@/components/tutor-directory/states';
import { TutorGate } from '@/components/tutor-services/tutor-gate';
import { Screen } from '@/components/ui';
import { isUuid } from '@/lib/groups/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** The tutor's page of one weekly time: rhythm, money, places, classes with Start, the roster (first name, age band and grade only). The route holds the time's id only. */
export default function TutorGroupSection() {
  const { spacing } = useAppTheme();
  const { sectionId } = useLocalSearchParams<{ sectionId: string }>();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TutorGate>{() => (isUuid(sectionId) ? <TutorSectionDetail key={sectionId} sectionId={sectionId} /> : <NothingHere />)}</TutorGate>
    </Screen>
  );
}

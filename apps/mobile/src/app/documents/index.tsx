import { useLocalSearchParams } from 'expo-router';
import { useEffect, useMemo, useState } from 'react';
import { ActivityIndicator, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { Chips } from '@/components/feed/chips';
import { ProblemBanner } from '@/components/problem-banner';
import { DocumentsView } from '@/components/reportcards/documents-view';
import { EmptyState, Screen, Text } from '@/components/ui';
import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { useMyChildren } from '@/lib/family/queries';
import { useRefreshReportcards } from '@/lib/reportcards/queries';
import { chooseChild } from '@/lib/reportcards/model';
import { purgeSharedFiles } from '@/lib/reportcards/share-device';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Issued report cards and transcripts: a student's own in each of their schools, or a guardian's view of one child (chips pick
 * the child). The route carries ids only: `studentId` (a guardian's child page) and `schoolId` (a notification, which names the
 * school and no child).
 */
export default function Documents() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { studentId, schoolId } = useLocalSearchParams<{ studentId?: string; schoolId?: string }>();
  const { activeRole } = useSession();
  const me = useMe();
  const refs = useMemo(() => studentRefs(me.data?.memberships), [me.data?.memberships]);
  const own = !studentId && activeRole !== 'guardian' && refs.length > 0;
  const children = useMyChildren(!!me.data && !own);
  const refreshReportcards = useRefreshReportcards();
  const [pickedSchool, setPickedSchool] = useState<string | null>(null);
  const [pickedChild, setPickedChild] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);

  // A PDF left in the cache by an app that was closed while the share sheet was open.
  useEffect(() => {
    purgeSharedFiles();
  }, []);

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([refreshReportcards(), own ? undefined : children.refetch()]);
    } finally {
      setRefreshing(false);
    }
  }

  const school = refs.find((ref) => ref.schoolId === (pickedSchool ?? schoolId)) ?? refs[0];
  const kids = (children.data?.children ?? []).filter((child) => child.permissions.canViewAcademics);
  const child = chooseChild(kids, pickedChild ?? studentId, schoolId);

  return (
    <Screen
      scroll
      edges={['bottom']}
      refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
      contentStyle={{ gap: spacing[4] }}>
      <ScreenBand title={t('mobile.reportcards.title')} subtitle={t('mobile.reportcards.subtitle')} icon={{ ios: 'doc.text', android: 'description' }} />
      {me.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : own && school ? (
        <>
          {refs.length > 1 ? (
            <Chips accessibilityLabel={t('mobile.reportcards.school.pick')} value={school.schoolId} onChange={setPickedSchool} chips={refs.map((ref) => ({ value: ref.schoolId, label: ref.schoolName }))} />
          ) : null}
          <DocumentsView key={school.schoolId} schoolId={school.schoolId} studentId={undefined} />
        </>
      ) : children.isPending ? (
        <ActivityIndicator color={colors.primary} />
      ) : children.isError ? (
        <ProblemBanner error={children.error} fallbackTitle={t('mobile.reportcards.loadFailed')} fallbackBody={t('mobile.reportcards.tryAgain')} onRetry={() => void children.refetch()} />
      ) : !child ? (
        <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.reportcards.title')} body={t('mobile.reportcards.child.none')} />
      ) : (
        <>
          {kids.length > 1 ? (
            <Chips accessibilityLabel={t('mobile.reportcards.child.pick')} value={child.studentId} onChange={setPickedChild} chips={kids.map((kid) => ({ value: kid.studentId, label: kid.givenName || kid.displayName }))} />
          ) : (
            <Text variant="heading">{child.displayName}</Text>
          )}
          {child.schools.length === 0 ? <Text>{t('mobile.reportcards.child.noSchools')}</Text> : null}
          {child.schools.map((entry) => (
            <View key={`${child.studentId}-${entry.schoolId}`} style={{ gap: spacing[3] }}>
              {child.schools.length > 1 ? <Text variant="heading">{entry.schoolName}</Text> : null}
              <DocumentsView schoolId={entry.schoolId} studentId={child.studentId} />
            </View>
          ))}
        </>
      )}
    </Screen>
  );
}

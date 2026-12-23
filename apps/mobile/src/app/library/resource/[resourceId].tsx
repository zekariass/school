import { useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ResourceViewer } from '@/components/library/resource-viewer';
import { LibraryState } from '@/components/library/state';
import { ReportSheet } from '@/components/moderation/report-sheet';
import { Button, Screen, Text } from '@/components/ui';
import { STATUS_LABEL, licenseLabel, typeLabel } from '@/lib/library/labels';
import { useResource } from '@/lib/library/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** One resource. Download, open and report come from what the API sent for this reader. Everything is plain text. */
export default function ResourceScreen() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { resourceId, schoolId } = useLocalSearchParams<{ resourceId: string; schoolId: string }>();
  const query = useResource(schoolId, resourceId);
  const [reporting, setReporting] = useState(false);
  const resource = query.data;
  // A refused refetch means access is gone: nothing old stays on the screen.
  const shown = query.isError ? undefined : resource;

  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }} refreshControl={<RefreshControl refreshing={query.isRefetching} onRefresh={() => void query.refetch()} tintColor={colors.primary} />}>
      {!shown ? (
        <LibraryState error={query.error} paused={query.fetchStatus === 'paused'} onRetry={() => void query.refetch()} />
      ) : (
        <>
          <View style={{ gap: spacing[1] }}>
            <Text variant="title">{shown.title}</Text>
            <Text variant="caption">{[t(typeLabel(shown.resourceType)), t(licenseLabel(shown.licenseType))].join(' · ')}</Text>
            {shown.status !== 'PUBLISHED' ? <Text variant="caption">{t(STATUS_LABEL[shown.status])}</Text> : null}
            {shown.authorName ? <Text>{shown.authorName}</Text> : null}
            {shown.publisher ? <Text variant="caption">{shown.publisher}</Text> : null}
            {shown.licenseDetails ? <Text variant="caption">{shown.licenseDetails}</Text> : null}
          </View>
          <ResourceViewer key={shown.media?.id ?? shown.id} resource={shown} />
          {shown.description ? <Text>{shown.description}</Text> : null}
          {shown.capabilities.canReport ? <Button fullWidth={false} variant="ghost" label={t('mobile.moderation.action')} onPress={() => setReporting(true)} /> : null}
          <ReportSheet target={reporting ? { type: 'LIBRARY_RESOURCE', id: shown.id, schoolId } : null} onClose={() => setReporting(false)} />
        </>
      )}
    </Screen>
  );
}

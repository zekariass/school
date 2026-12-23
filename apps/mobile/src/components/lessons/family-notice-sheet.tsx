import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { noticeKey } from '@/lib/lessons/keys';
import { useFamilyNotice } from '@/lib/lessons/queries';
import { acceptFamilyNotice } from '@/lib/lessons/requests';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Failure } from '../tutor-directory/states';
import { Button, Sheet, Text } from '../ui';

/**
 * The family notice: the lesson's audio and video pass through a third-party provider, and a booking adult accepts the version in
 * force before a lesson is held. The text is the API's (plain text, in the reader's language, never a link or markup); accepting
 * sends exactly that version, then the screen asks for the hold again. Nothing is stored: closing the sheet changes nothing. `group` says
 * "class" instead of "lesson" in the two sentences around the API's text (a group class's enrolment asks for the same notice).
 */
export function FamilyNoticeSheet({ onAccepted, onClose, group = false }: { onAccepted: () => void; onClose: () => void; group?: boolean }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const client = useQueryClient();
  const notice = useFamilyNotice(true);
  const accept = useMutation({
    gcTime: 0,
    mutationFn: (versionId: string) => acceptFamilyNotice(versionId),
    onSuccess: () => {
      void client.removeQueries({ queryKey: noticeKey });
      onAccepted();
    },
  });
  useAnnounce(accept.isError ? t('mobile.lessons.notice.acceptFailed') : null);
  const versionId = notice.data?.versionId;

  return (
    <Sheet visible title={notice.data?.title || t(group ? 'mobile.groups.notice.title' : 'mobile.lessons.notice.title')} titleLanguage={notice.data?.languageCode} onClose={onClose}>
      <Text>{t(group ? 'mobile.groups.notice.intro' : 'mobile.lessons.notice.intro')}</Text>
      {notice.isError ? <Failure error={notice.error} fallback={t('mobile.lessons.notice.loadFailed')} onRetry={() => void notice.refetch()} /> : null}
      {notice.isPending && notice.fetchStatus !== 'idle' ? <ActivityIndicator color={colors.primary} /> : null}
      {notice.data?.content ? (
        <View style={{ gap: spacing[2] }}>
          <Text selectable>{notice.data.content}</Text>
        </View>
      ) : null}
      {accept.isError ? <ProblemBanner error={accept.error} fallbackTitle={t('mobile.lessons.notice.acceptFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button label={t('mobile.lessons.notice.accept')} disabled={!versionId} loading={accept.isPending} onPress={() => versionId && accept.mutate(versionId)} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}

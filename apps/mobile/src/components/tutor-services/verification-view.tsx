import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { useMe } from '@/lib/auth/use-me';
import { formatCivilDate } from '@/lib/calendar/format-instant';
import { deletePrepared, discardUpload, pickPhoto, prepareImage, uploadImage } from '@/lib/media/upload';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { ownVerificationKey } from '@/lib/tutoring/keys';
import {
  canUpload,
  documentState,
  knownReason,
  verificationStage,
  type TutorVerification,
  type VerificationRequirement,
} from '@/lib/tutoring/verification';
import { attachDocument, submitVerification, useOwnVerification } from '@/lib/tutoring/verification-requests';

import { ProblemBanner } from '../problem-banner';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { Button, Card, EmptyState, Tag, Text } from '../ui';

/**
 * The tutor's verification on the phone (U-62): what the country asks, the state of each document and, for a document that expires (a
 * police clearance), the day it stops counting; a tutor uploads a new photo of a document (a first one, a replacement, or a renewal of one that
 * expired or was rejected) and submits. The photo is shrunk to JPEG on the phone, uploaded straight to storage and attached; it is never
 * shown back (only a reviewer opens it). Everything here lives in memory: no status, date or document is stored on the phone.
 */
export function VerificationView() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const me = useMe();
  const verification = useOwnVerification();
  const retry = () => void verification.refetch();
  if (verification.isError && !verification.data) return <Failure error={verification.error} fallback={t('mobile.tutorVerification.loadFailed')} onRetry={retry} />;
  if (!verification.data) return verification.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  return (
    <View style={{ gap: spacing[4] }}>
      <VerificationPanel view={verification.data} userId={me.data?.id} />
    </View>
  );
}

function VerificationPanel({ view, userId }: { view: TutorVerification; userId: string | undefined }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const stage = verificationStage(view);
  const reason = knownReason(view.reasonCode);
  const requirements = view.requirements ?? [];

  const submit = useMutation({
    gcTime: 0,
    mutationFn: submitVerification,
    onSuccess: (next) => queryClient.setQueryData(ownVerificationKey, next),
  });

  return (
    <View style={{ gap: spacing[4] }}>
      <Text tone="muted">{t('mobile.tutorVerification.hint')}</Text>
      <Card accessibilityRole="summary">
        <Text variant="heading">{t(`mobile.tutorVerification.stage.${stage}`)}</Text>
        {(stage === 'needsInfo' || stage === 'rejected') && reason ? <Text>{t(`mobile.tutorVerification.reason.${reason}`)}</Text> : null}
        {!view.canEditDocuments && stage === 'waiting' ? <Text variant="caption">{t('mobile.tutorVerification.locked')}</Text> : null}
      </Card>
      {requirements.length === 0 ? (
        <EmptyState icon={{ ios: 'doc.text', android: 'description' }} title={t('mobile.tutorVerification.emptyTitle')} body={t('mobile.tutorVerification.empty')} />
      ) : (
        requirements.map((requirement) => <RequirementCard key={requirement.code} requirement={requirement} view={view} userId={userId} />)
      )}
      {submit.isError ? <ProblemBanner error={submit.error} fallbackTitle={t('mobile.tutorVerification.submitFailedTitle')} fallbackBody={t('mobile.tutorVerification.submitFailed')} /> : null}
      {view.canSubmit ? (
        <View style={{ gap: spacing[2] }}>
          <Text variant="caption">{t('mobile.tutorVerification.submitHint')}</Text>
          <Button label={t('mobile.tutorVerification.submit')} loading={submit.isPending} onPress={() => submit.mutate()} />
        </View>
      ) : null}
    </View>
  );
}

function RequirementCard({ requirement, view, userId }: { requirement: VerificationRequirement; view: TutorVerification; userId: string | undefined }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { locale, calendar } = usePreferences();
  const state = documentState(requirement);
  const expiresOn = requirement.document?.expiresOn;
  const renewing = state === 'expired' || requirement.document?.reasonCode === 'EXPIRED';
  return (
    <Card>
      <View style={{ gap: spacing[2] }}>
        <Text variant="heading">{requirement.name}</Text>
        <Text variant="caption">
          {[
            requirement.mandatory ? t('mobile.tutorVerification.mandatory') : t('mobile.tutorVerification.optional'),
            requirement.requiredForMinors ? t('mobile.tutorVerification.minorsRequired') : undefined,
            requirement.validityMonths ? t('mobile.tutorVerification.validity', { months: requirement.validityMonths }) : undefined,
          ]
            .filter(Boolean)
            .join(' · ')}
        </Text>
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
          <Tag label={t(`mobile.tutorVerification.document.${state}`)} tone={state === 'accepted' ? 'primary' : 'neutral'} />
        </View>
        {expiresOn && (state === 'accepted' || state === 'expired') ? (
          <Text variant="caption">{t(state === 'expired' ? 'mobile.tutorVerification.expiredOn' : 'mobile.tutorVerification.expiresOn', { date: formatCivilDate(expiresOn, { locale, calendar }) })}</Text>
        ) : null}
        {renewing ? <Text variant="caption">{t('mobile.tutorVerification.expiredHint')}</Text> : null}
        {state === 'rejected' && requirement.document?.reasonCode && requirement.document.reasonCode !== 'EXPIRED' ? (
          <Text variant="caption">{t(`mobile.tutorVerification.reason.${knownReason(requirement.document.reasonCode) ?? 'OTHER'}`)}</Text>
        ) : null}
        {canUpload(view, requirement) && requirement.code && userId ? (
          <UploadButton code={requirement.code} userId={userId} label={t(state === 'missing' ? 'mobile.tutorVerification.choose' : renewing ? 'mobile.tutorVerification.renew' : 'mobile.tutorVerification.replace')} />
        ) : null}
      </View>
    </Card>
  );
}

type Stage = 'idle' | 'working';

/** Pick a photo (the library, or the camera when the library offers none), shrink it, upload it, attach it; the converted copy is deleted either way. */
function UploadButton({ code, userId, label }: { code: string; userId: string; label: string }) {
  const t = useTranslations();
  const queryClient = useQueryClient();
  const [stage, setStage] = useState<Stage>('idle');
  const [message, setMessage] = useState<string | null>(null);
  useAnnounce(message);

  const attach = useMutation({
    gcTime: 0,
    mutationFn: async (mediaId: string) => attachDocument(code, mediaId),
    onSuccess: (next) => queryClient.setQueryData(ownVerificationKey, next),
  });

  const run = async (source: 'camera' | 'library') => {
    setMessage(null);
    const picked = await pickPhoto(source);
    if (picked.status === 'cancelled') return;
    if (picked.status !== 'picked') {
      setMessage(picked.status === 'denied' ? t(source === 'camera' ? 'media.picker.cameraDenied' : 'media.picker.libraryDenied') : t('media.errors.processing'));
      return;
    }
    setStage('working');
    let uploaded: string | null = null;
    let preparedUri: string | null = null;
    try {
      const image = await prepareImage(picked.asset);
      preparedUri = image.uri;
      uploaded = await uploadImage({ purpose: 'VERIFICATION_DOC', context: { type: 'USER', id: userId }, image });
      await attach.mutateAsync(uploaded);
      uploaded = null;
    } catch {
      // The photo that was uploaded but not attached is released; the screen says it did not work and the person tries again.
      if (uploaded) void discardUpload(uploaded);
      setMessage(t('mobile.tutorVerification.uploadFailed'));
    } finally {
      if (preparedUri) deletePrepared(preparedUri);
      setStage('idle');
    }
  };

  return (
    <View style={{ gap: 8 }}>
      <Button label={label} variant="secondary" loading={stage === 'working'} onPress={() => void run('library')} />
      <Button label={t('mobile.tutorVerification.takePhoto')} variant="secondary" disabled={stage === 'working'} onPress={() => void run('camera')} />
      {message ? (
        <Text variant="caption" accessibilityRole="alert">
          {message}
        </Text>
      ) : null}
    </View>
  );
}

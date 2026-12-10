import { useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { router, usePreventRemove } from 'expo-router';
import { useRef, useState } from 'react';
import { Alert, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ApiRequestError } from '@/lib/api-error';
import { RETRY_LABEL, retryAfterParts } from '@/lib/moderation/failure';
import { keepAttemptAfter } from '@/lib/moderation/report';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { capabilitiesKey, inquiryKey, LIST_PREFIX } from '@/lib/tutor-inquiries/keys';
import { AGE_LABEL, ROLE_CHOICE_LABEL, START_PROBLEM_LABEL } from '@/lib/tutor-inquiries/labels';
import {
  EMPTY_DRAFT,
  ageBandsFor,
  buildStartRequest,
  classifyStartFailure,
  cleanBody,
  startAttemptFor,
  validateStart,
  withRole,
  type StartAttempt,
  type StartDraft,
  type StartFailure,
  type StartInvalid,
} from '@/lib/tutor-inquiries/model';
import { startInquiry } from '@/lib/tutor-inquiries/requests';
import type { AgeBand, InquiryCapabilities, InquiryNotice, InquirerRole } from '@/lib/tutor-inquiries/types';

import { ChoiceField } from '../tutor-directory/choice-field';
import { Button, Card, Text, TextField } from '../ui';

/**
 * The first message to a tutor. What the tutor learns is only what this form asks: who it is for (a child or oneself), the age
 * band, one of the tutor's own listed subjects and the words. There is no field for a name of a child, a school or a phone. The
 * API's family notice is shown in full first and the person says they read it (its version goes with the request). The draft lives in
 * this component's state only; leaving with words typed asks first. Retrying the same unchanged message reuses its ids so it can
 * never open two inquiries.
 */
export function StartForm({
  tutorId,
  tutorName,
  subjects,
  capabilities,
  notice,
}: {
  tutorId: string;
  tutorName: string;
  subjects: readonly string[];
  capabilities: InquiryCapabilities;
  notice: InquiryNotice;
}) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const client = useQueryClient();
  const [draft, setDraft] = useState<StartDraft>(EMPTY_DRAFT);
  const [shown, setShown] = useState<StartInvalid | null>(null);
  const [failure, setFailure] = useState<StartFailure | null>(null);
  const [sending, setSending] = useState(false);
  const [done, setDone] = useState(false);
  const attempt = useRef<StartAttempt | null>(null);

  const bands = ageBandsFor(draft.role, capabilities);
  const max = capabilities.firstMessageMaxChars;
  const length = cleanBody(draft.body).length;
  const dirty = !done && draft.body.trim().length > 0;

  // Set the moment the API accepted the message, before the screen is replaced (state would still say "dirty" for that tick).
  const sent = useRef(false);
  usePreventRemove(dirty, ({ repeat }) => {
    if (sent.current) {
      repeat();
      return;
    }
    Alert.alert(t('mobile.tutorInquiries.start.leaveTitle'), t('mobile.tutorInquiries.start.leaveBody'), [
      { text: t('mobile.tutorInquiries.start.leaveStay'), style: 'cancel' },
      { text: t('mobile.tutorInquiries.start.leave'), style: 'destructive', onPress: repeat },
    ]);
  });

  const change = (patch: Partial<StartDraft>) => {
    setDraft((current) => ({ ...current, ...patch }));
    setShown(null);
  };

  async function send() {
    if (sending) return;
    const problem = validateStart(draft, capabilities);
    setShown(problem);
    if (problem) return;
    setFailure(null);
    // Placeholder ids: the fingerprint decides whether the previous attempt's ids are kept.
    const probe = buildStartRequest(tutorId, draft, capabilities, notice, '');
    if (!probe) return;
    const { clientRequestId: _omit, ...rest } = probe;
    attempt.current = startAttemptFor(attempt.current, rest, randomUUID);
    const request = { ...rest, clientRequestId: attempt.current.clientRequestId };
    setSending(true);
    try {
      const view = await startInquiry(request, { idempotencyKey: attempt.current.idempotencyKey });
      attempt.current = null;
      sent.current = true;
      setDone(true);
      client.setQueryData(inquiryKey(view.summary.id), view);
      void client.invalidateQueries({ queryKey: LIST_PREFIX });
      // The words are not kept a moment longer than needed.
      setDraft(EMPTY_DRAFT);
      router.replace({ pathname: '/tutor-inquiries/[inquiryId]', params: { inquiryId: view.summary.id } });
    } catch (error) {
      const status = error instanceof ApiRequestError ? error.status : undefined;
      if (!keepAttemptAfter(status)) attempt.current = null;
      const classified = classifyStartFailure(error);
      if (classified.kind === 'noticeChanged') {
        // The notice in force changed while the form was open: read again, shown again, and read again by the person.
        setDraft((current) => ({ ...current, noticeRead: false }));
        void client.invalidateQueries({ queryKey: capabilitiesKey });
      }
      setFailure(classified);
      setSending(false);
    }
  }

  const failureText = failure ? describeFailure(failure, t) : null;
  const problemText = shown ? t(START_PROBLEM_LABEL[shown], { max }) : null;

  return (
    <View style={{ gap: spacing[4] }}>
      <Text variant="title">{t('mobile.tutorInquiries.start.heading', { name: tutorName })}</Text>
      <Text tone="muted">{t('mobile.tutorInquiries.start.intro')}</Text>

      <Card>
        <Text variant="heading" accessibilityRole="header">
          {notice.title}
        </Text>
        <Text>{notice.content}</Text>
        <Pressable
          accessibilityRole="checkbox"
          accessibilityState={{ checked: draft.noticeRead, disabled: sending }}
          accessibilityLabel={t('mobile.tutorInquiries.start.noticeRead')}
          disabled={sending}
          onPress={() => change({ noticeRead: !draft.noticeRead })}
          style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget }}>
          <View
            style={{
              width: 26,
              height: 26,
              borderRadius: 6,
              borderWidth: 2,
              borderColor: colors.primary,
              backgroundColor: draft.noticeRead ? colors.primary : 'transparent',
              alignItems: 'center',
              justifyContent: 'center',
            }}>
            {draft.noticeRead ? <Text tone="onPrimary" dense style={{ fontWeight: '700' }}>{'✓'}</Text> : null}
          </View>
          <Text style={{ flex: 1 }}>{t('mobile.tutorInquiries.start.noticeRead')}</Text>
        </Pressable>
      </Card>

      <View style={{ gap: spacing[2] }} accessibilityRole="radiogroup" accessibilityLabel={t('mobile.tutorInquiries.start.roleLabel')}>
        <Text variant="label">{t('mobile.tutorInquiries.start.roleLabel')}</Text>
        {(['PARENT', 'LEARNER'] as const).map((role: InquirerRole) => (
          <Radio key={role} label={t(ROLE_CHOICE_LABEL[role])} selected={draft.role === role} disabled={sending} onPress={() => change(withRole(draft, role, capabilities))} />
        ))}
      </View>

      {draft.role ? (
        <View style={{ gap: spacing[2] }} accessibilityRole="radiogroup" accessibilityLabel={t('mobile.tutorInquiries.start.ageLabel')}>
          <Text variant="label">{t(draft.role === 'LEARNER' ? 'mobile.tutorInquiries.start.ageLabelSelf' : 'mobile.tutorInquiries.start.ageLabel')}</Text>
          {bands.map((band: AgeBand) => (
            <Radio key={band} label={t(AGE_LABEL[band])} selected={draft.ageBand === band} disabled={sending} onPress={() => change({ ageBand: band })} />
          ))}
        </View>
      ) : null}

      {subjects.length > 0 ? (
        <ChoiceField
          label={t('mobile.tutorInquiries.start.subjectLabel')}
          noneLabel={t('mobile.tutorInquiries.start.subjectNone')}
          value={draft.subject}
          options={subjects.map((name) => ({ value: name, label: name }))}
          onChange={(subject) => change({ subject })}
        />
      ) : null}

      <View style={{ gap: spacing[2] }}>
        <TextField
          label={t('mobile.tutorInquiries.start.bodyLabel')}
          hint={t('mobile.tutorInquiries.start.bodyHint')}
          value={draft.body}
          onChangeText={(body) => change({ body })}
          multiline
          editable={!sending}
          autoCapitalize="sentences"
          dataDetectorTypes="none"
          textAlignVertical="top"
          style={{ minHeight: 140, borderRadius: radii.lg }}
          error={shown === 'bodyRequired' || shown === 'bodyTooLong' ? (problemText ?? undefined) : undefined}
        />
        <Text variant="caption" tone={length > max ? 'destructive' : 'muted'} style={{ textAlign: 'right' }}>
          {t('mobile.tutorInquiries.composer.count', { count: length, max })}
        </Text>
      </View>

      {problemText && shown !== 'bodyRequired' && shown !== 'bodyTooLong' ? (
        <Text tone="destructive" accessibilityRole="alert" accessibilityLiveRegion="polite">
          {problemText}
        </Text>
      ) : null}
      {failureText ? (
        <Text tone="destructive" accessibilityRole="alert" accessibilityLiveRegion="polite">
          {failureText}
        </Text>
      ) : null}

      <Button label={t('mobile.tutorInquiries.start.send')} loading={sending} onPress={() => void send()} />
    </View>
  );
}

function describeFailure(failure: StartFailure, t: ReturnType<typeof useTranslations>): string {
  if (failure.kind === 'offline') return t('mobile.tutorInquiries.start.offline');
  const base = failure.detail ?? t('mobile.tutorInquiries.start.failed');
  if (failure.kind === 'rateLimited' && failure.retryAfterSeconds) {
    const { unit, value } = retryAfterParts(failure.retryAfterSeconds);
    return `${base} ${t(RETRY_LABEL[unit], { value })}`;
  }
  return base;
}

function Radio({ label, selected, disabled, onPress }: { label: string; selected: boolean; disabled: boolean; onPress: () => void }) {
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  return (
    <Pressable
      accessibilityRole="radio"
      accessibilityState={{ selected, disabled }}
      accessibilityLabel={label}
      disabled={disabled}
      onPress={onPress}
      style={{
        minHeight: minTouchTarget,
        justifyContent: 'center',
        paddingHorizontal: spacing[4],
        paddingVertical: spacing[2],
        borderRadius: radii.lg,
        borderWidth: selected ? 2 : 1,
        borderColor: selected ? colors.primary : colors.border,
        backgroundColor: selected ? colors.accent : colors.card,
      }}>
      <Text variant="label">{label}</Text>
    </Pressable>
  );
}

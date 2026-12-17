import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { Stack, router, useFocusEffect, useLocalSearchParams, usePreventRemove } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AccessibilityInfo, ActivityIndicator, Alert, AppState, FlatList, KeyboardAvoidingView, Platform, Pressable, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { ReportSheet } from '@/components/moderation/report-sheet';
import { InquiryBubble, PendingInquiryMessage, useOtherLabel } from '@/components/tutor-inquiries/message-bubble';
import { NoticeBar } from '@/components/tutor-inquiries/notice-bar';
import { ReplyComposer } from '@/components/tutor-inquiries/reply-composer';
import { Failure, NeedsConnection, NothingHere } from '@/components/tutor-inquiries/states';
import { Button, Sheet, Text } from '@/components/ui';
import { useAnnounce } from '@/lib/a11y/use-announce';
import { problemOf, ApiRequestError } from '@/lib/api-error';
import { useClock } from '@/lib/feed/use-clock';
import { openConversation } from '@/lib/messaging/live-status';
import type { ReportTarget } from '@/lib/moderation/types';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { AGE_LABEL, CLOSED_LABEL, ROLE_LABEL, STATE_LABEL } from '@/lib/tutor-inquiries/labels';
import { INQUIRY_PREFIX, LIST_PREFIX, inquiryKey } from '@/lib/tutor-inquiries/keys';
import { canReportMessage, closedNote, counterpartOf, inquiryState, reportableTutorId } from '@/lib/tutor-inquiries/model';
import { buildTimeline, incomingFromOthers, type TimelineItem } from '@/lib/tutor-inquiries/pages';
import { useInquiry, useInquiryMessages, useInquiryPolling } from '@/lib/tutor-inquiries/queries';
import { blockPerson, closeInquiry } from '@/lib/tutor-inquiries/requests';
import { markInquiryRead, outbox, useOutboxEntries } from '@/lib/tutor-inquiries/runtime';
import type { InquiryMessage, InquiryView } from '@/lib/tutor-inquiries/types';
import { SCREEN_INSET } from '@/lib/theme/layout';

/**
 * One tutor conversation. The words, the names and the age band are in memory only. What the screen offers comes from the API's
 * flags (`canPost`, `canClose`, `canBlock`) and its status; the words of the notices and of the refusals are the API's own. The
 * person who was blocked is told nothing beyond "closed". Every action is checked again by the server.
 */
export default function InquiryScreen() {
  const { colors, spacing } = useAppTheme();
  const { inquiryId } = useLocalSearchParams<{ inquiryId: string }>();
  const inquiry = useInquiry(inquiryId);

  if (inquiry.isPending) {
    // Offline the first read waits for the network: say so instead of an endless spinner.
    return (
      <View style={{ flex: 1, backgroundColor: colors.background, alignItems: 'center', justifyContent: 'center', padding: spacing[5], paddingHorizontal: SCREEN_INSET }}>
        {inquiry.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void inquiry.refetch()} /> : <ActivityIndicator color={colors.primary} />}
      </View>
    );
  }
  if (inquiry.isError || !inquiry.data) {
    const gone = inquiry.error instanceof ApiRequestError && (inquiry.error.status === 404 || inquiry.error.status === 403);
    return (
      <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background, padding: spacing[5], paddingHorizontal: SCREEN_INSET, justifyContent: 'center' }}>
        {gone ? <NothingHere onBack={() => (router.canGoBack() ? router.back() : router.replace('/'))} /> : <Failure error={inquiry.error} onRetry={() => void inquiry.refetch()} />}
      </SafeAreaView>
    );
  }
  return <Conversation view={inquiry.data} inquiryId={inquiryId!} />;
}

function Conversation({ view, inquiryId }: { view: InquiryView; inquiryId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const client = useQueryClient();
  const now = useClock(30_000);
  const summary = view.summary;
  const state = inquiryState(view);
  const other = useOtherLabel(summary);
  const { query, messages } = useInquiryMessages(inquiryId);
  useInquiryPolling(inquiryId);

  const entries = useOutboxEntries();
  const pending = useMemo(() => entries.filter((entry) => entry.conversationId === inquiryId), [entries, inquiryId]);
  const timeline = useMemo(() => buildTimeline(messages, pending), [messages, pending]);

  // Memory only: the message being reported (its id), or the tutor's profile (the tutor's id). The shared report sheet takes ids.
  const [reporting, setReporting] = useState<ReportTarget | null>(null);
  const [options, setOptions] = useState<InquiryMessage | null>(null);
  const [menu, setMenu] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);

  // The inquiry is open: a push for it needs no banner (see `lib/notifications/push.ts`).
  useFocusEffect(useCallback(() => openConversation.open(inquiryId), [inquiryId]));

  // Reading: tell the API once the newest message is on screen (and again when a newer one arrives while it is open).
  const newestId = messages[0]?.id;
  useFocusEffect(
    useCallback(() => {
      if (!newestId && !query.isSuccess) return;
      const timer = setTimeout(() => {
        if (AppState.currentState === 'active') void markInquiryRead(client, inquiryId);
      }, 600);
      return () => clearTimeout(timer);
    }, [client, inquiryId, newestId, query.isSuccess]),
  );

  // Screen readers hear that a message arrived (who wrote it, not what: the list holds the words).
  const known = useRef<InquiryMessage[] | null>(null);
  useEffect(() => {
    if (!query.isSuccess) return;
    const previous = known.current;
    known.current = messages;
    if (!previous) return;
    if (incomingFromOthers(previous, messages).length > 0) AccessibilityInfo.announceForAccessibility(t('mobile.tutorInquiries.a11y.newMessage', { name: other }));
  }, [messages, other, query.isSuccess, t]);

  // Leaving with messages that are not sent yet: say what happens to them.
  const [guard, setGuard] = useState(true);
  usePreventRemove(guard && pending.some((entry) => entry.status !== 'sent'), ({ repeat }) => {
    Alert.alert(t('mobile.tutorInquiries.unsent.title'), t('mobile.tutorInquiries.unsent.body'), [
      { text: t('mobile.tutorInquiries.unsent.stay'), style: 'cancel' },
      {
        text: t('mobile.tutorInquiries.unsent.leave'),
        style: 'destructive',
        onPress: () => {
          // The words are really dropped: nothing of this inquiry is left in the outbox to be sent later by itself.
          for (const entry of outbox.entriesOf(inquiryId)) outbox.discard(entry.clientMessageId);
          setGuard(false);
          repeat();
        },
      },
    ]);
  });

  const afterAction = useCallback(() => {
    void client.invalidateQueries({ queryKey: inquiryKey(inquiryId) });
    void client.invalidateQueries({ queryKey: LIST_PREFIX });
    void client.invalidateQueries({ queryKey: INQUIRY_PREFIX });
  }, [client, inquiryId]);

  const close = useMutation({
    gcTime: 0,
    mutationFn: () => closeInquiry(inquiryId),
    onSuccess: (updated) => {
      setProblem(null);
      client.setQueryData(inquiryKey(inquiryId), updated);
      afterAction();
    },
    onError: (error) => setProblem(problemOf(error)?.detail ?? t('mobile.tutorInquiries.actions.failed')),
  });
  const block = useMutation({
    gcTime: 0,
    mutationFn: () => blockPerson(inquiryId),
    onSuccess: () => {
      setProblem(null);
      afterAction();
    },
    onError: (error) => setProblem(problemOf(error)?.detail ?? t('mobile.tutorInquiries.actions.failed')),
  });

  function confirmClose() {
    setMenu(false);
    Alert.alert(t('mobile.tutorInquiries.actions.closeTitle'), t('mobile.tutorInquiries.actions.closeBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.tutorInquiries.actions.close'), style: 'destructive', onPress: () => close.mutate() },
    ]);
  }
  function confirmBlock() {
    setMenu(false);
    Alert.alert(t('mobile.tutorInquiries.actions.blockTitle'), t('mobile.tutorInquiries.actions.blockBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.tutorInquiries.actions.block'), style: 'destructive', onPress: () => block.mutate() },
    ]);
  }

  const tutorId = reportableTutorId(summary);
  const who = counterpartOf(summary);
  const heading = who.kind === 'tutor' ? (who.name ?? t('mobile.tutorInquiries.tutorFallback')) : t(ROLE_LABEL[who.role]);
  const detail = [t(AGE_LABEL[summary.ageBand]), summary.subjectName].filter(Boolean).join(' · ');

  const send = useCallback(
    (body: string) => {
      outbox.enqueue({ clientMessageId: randomUUID(), conversationId: inquiryId, body });
    },
    [inquiryId],
  );

  const renderItem = useCallback(
    ({ item }: { item: TimelineItem }) => {
      if (item.kind === 'pending') {
        return <PendingInquiryMessage entry={item.entry} onRetry={() => outbox.retryNow(item.entry.clientMessageId)} onDiscard={() => outbox.discard(item.entry.clientMessageId)} />;
      }
      const message = item.message;
      return <InquiryBubble message={message} other={other} noticeLanguage={view.safetyNotice?.languageCode} now={now} onOpenOptions={canReportMessage(message) ? () => setOptions(message) : undefined} />;
    },
    [now, other, view.safetyNotice?.languageCode],
  );

  useAnnounce(problem);
  const busy = close.isPending || block.isPending;
  const note = closedNote(summary);

  return (
    <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background }}>
      <Stack.Screen
        options={{
          headerRight: () => (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={t('mobile.tutorInquiries.actions.open')}
              hitSlop={8}
              onPress={() => setMenu(true)}
              style={{ width: 44, height: 44, alignItems: 'center', justifyContent: 'center' }}>
              <SymbolView name={{ ios: 'ellipsis.circle', android: 'more_vert', web: 'more_vert' }} size={22} tintColor={colors.primary} />
            </Pressable>
          ),
        }}
      />
      <KeyboardAvoidingView behavior={Platform.OS === 'ios' ? 'padding' : undefined} style={{ flex: 1 }}>
        <View style={{ paddingHorizontal: spacing[4], paddingTop: spacing[2], gap: 2 }}>
          <Text variant="heading" numberOfLines={1}>
            {heading}
          </Text>
          <Text variant="caption" numberOfLines={2}>
            {[detail, t(STATE_LABEL[state])].filter(Boolean).join(' · ')}
          </Text>
        </View>
        {view.safetyNotice ? <NoticeBar notice={view.safetyNotice} /> : null}
        {problem ? (
          <View style={{ paddingHorizontal: spacing[4], paddingTop: spacing[2] }}>
            <Text tone="destructive" accessibilityRole="alert" accessibilityLiveRegion="polite">
              {problem}
            </Text>
          </View>
        ) : null}

        <FlatList
          inverted
          data={timeline}
          keyExtractor={(item) => item.key}
          renderItem={renderItem}
          onEndReachedThreshold={0.5}
          onEndReached={() => {
            if (query.hasNextPage && !query.isFetchingNextPage) void query.fetchNextPage();
          }}
          initialNumToRender={14}
          windowSize={9}
          keyboardShouldPersistTaps="handled"
          keyboardDismissMode="interactive"
          contentContainerStyle={{ paddingVertical: spacing[3], flexGrow: 1 }}
          ListFooterComponent={
            query.isFetchingNextPage ? (
              <ActivityIndicator color={colors.primary} style={{ paddingVertical: spacing[3] }} />
            ) : query.isError && messages.length > 0 ? (
              <View style={{ padding: spacing[3], alignItems: 'center' }}>
                <Button variant="ghost" fullWidth={false} label={t('mobile.tutorInquiries.conversation.olderFailed')} onPress={() => void query.fetchNextPage()} />
              </View>
            ) : undefined
          }
          ListEmptyComponent={
            query.isPending ? (
              <View style={{ transform: [{ scaleY: -1 }], paddingVertical: spacing[8] }}>
                <ActivityIndicator color={colors.primary} />
              </View>
            ) : query.isError ? (
              <View style={{ transform: [{ scaleY: -1 }], padding: spacing[4] }}>
                <Failure error={query.error} onRetry={() => void query.refetch()} />
              </View>
            ) : (
              <View style={{ transform: [{ scaleY: -1 }], padding: spacing[6], alignItems: 'center' }}>
                <Text tone="muted" style={{ textAlign: 'center' }}>
                  {t('mobile.tutorInquiries.conversation.empty')}
                </Text>
              </View>
            )
          }
        />

        {state === 'open' ? (
          <ReplyComposer onSend={send} />
        ) : (
          <View accessible accessibilityRole="text" style={{ padding: spacing[4], borderTopWidth: 1, borderTopColor: colors.border, backgroundColor: colors.muted }}>
            <Text variant="caption" style={{ textAlign: 'center', color: colors.foreground }}>
              {state === 'closed' ? t(CLOSED_LABEL[note]) : t('mobile.tutorInquiries.conversation.readOnly')}
            </Text>
          </View>
        )}
      </KeyboardAvoidingView>

      <Sheet visible={menu} onClose={() => setMenu(false)} title={t('mobile.tutorInquiries.actions.title')}>
        {tutorId ? (
          <Button
            variant="ghost"
            label={t('mobile.tutorInquiries.actions.reportProfile')}
            onPress={() => {
              setMenu(false);
              setReporting({ type: 'TUTOR_PROFILE', id: tutorId, schoolId: null });
            }}
          />
        ) : null}
        {view.canClose ? <Button variant="ghost" label={t('mobile.tutorInquiries.actions.close')} disabled={busy} onPress={confirmClose} /> : null}
        {view.canBlock ? <Button variant="destructive" label={t('mobile.tutorInquiries.actions.block')} disabled={busy} onPress={confirmBlock} /> : null}
        <Button variant="ghost" label={t('mobile.tutorInquiries.actions.blockList')} onPress={() => (setMenu(false), router.push('/tutor-inquiries/blocked'))} />
      </Sheet>

      <Sheet visible={options !== null} onClose={() => setOptions(null)} title={t('mobile.tutorInquiries.message.optionsTitle')}>
        <Button
          variant="ghost"
          label={t('mobile.tutorInquiries.message.report')}
          onPress={() => {
            if (options) setReporting({ type: 'MESSAGE', id: options.id, schoolId: null });
            setOptions(null);
          }}
        />
      </Sheet>
      <ReportSheet target={reporting} onClose={() => setReporting(null)} />
    </SafeAreaView>
  );
}

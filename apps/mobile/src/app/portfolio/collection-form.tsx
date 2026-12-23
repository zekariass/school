import { useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { router, useLocalSearchParams, usePreventRemove } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { useRef, useState } from 'react';
import { ActivityIndicator, Alert, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Chips } from '@/components/feed/chips';
import { NeedsConnection } from '@/components/portfolio/needs-connection';
import { ProblemBanner } from '@/components/problem-banner';
import { Button, Screen, Text, TextField } from '@/components/ui';
import { useMyClasses } from '@/lib/people/queries';
import { COLLECTION_LIMITS, COLLECTION_TYPES, collectionAudiences, createBody, draftOf, toggleItem, updateBody, type CollectionDraft } from '@/lib/portfolio/collections';
import { COLLECTION_TYPE_LABEL, VISIBILITY_LABEL } from '@/lib/portfolio/labels';
import { needsConnection } from '@/lib/portfolio/model';
import { refreshPortfolio, useCollection, useMyItems, usePortfolioCapabilities } from '@/lib/portfolio/queries';
import { createCollection, updateCollection } from '@/lib/portfolio/requests';
import type { PortfolioCollection } from '@/lib/portfolio/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** Makes or changes a collection. What is typed lives in this screen's state only: saving needs a connection. */
export default function CollectionForm() {
  const { colors } = useAppTheme();
  const { schoolId, collectionId } = useLocalSearchParams<{ schoolId: string; collectionId?: string }>();
  const existing = useCollection(schoolId, collectionId);
  if (collectionId && !existing.data) {
    return (
      <Screen edges={['bottom']}>
        {needsConnection(existing.error) || existing.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void existing.refetch()} /> : <ActivityIndicator color={colors.primary} />}
      </Screen>
    );
  }
  return <Form schoolId={schoolId} existing={existing.data ?? null} />;
}

function Form({ schoolId, existing }: { schoolId: string; existing: PortfolioCollection | null }) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const queryClient = useQueryClient();
  const caps = usePortfolioCapabilities(schoolId);
  const { query, items } = useMyItems(schoolId, null);
  const classes = useMyClasses();
  const [before] = useState(() => draftOf(existing));
  const [draft, setDraft] = useState<CollectionDraft>(before);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<unknown>(null);
  const key = useRef<{ body: string; key: string } | null>(null);
  const set = (change: Partial<CollectionDraft>) => setDraft((current) => ({ ...current, ...change }));
  const dirty = JSON.stringify(draft) !== JSON.stringify(before);

  const disableGuard = usePreventRemove(dirty, ({ repeat }) => {
    Alert.alert(t('mobile.portfolio.compose.discardTitle'), t('mobile.portfolio.compose.discardBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.portfolio.collections.form.discard'), style: 'destructive', onPress: repeat },
    ]);
  });

  async function save() {
    setBusy(true);
    setProblem(null);
    try {
      if (existing) {
        await updateCollection(schoolId, existing.id, updateBody(before, draft));
      } else {
        const body = createBody(draft);
        const text = JSON.stringify(body);
        if (key.current?.body !== text) key.current = { body: text, key: randomUUID() };
        await createCollection(schoolId, body, { idempotencyKey: key.current.key });
      }
      disableGuard();
      await refreshPortfolio(queryClient);
      router.back();
    } catch (error) {
      setProblem(error);
    } finally {
      setBusy(false);
    }
  }

  const myClasses = (classes.data ?? []).filter((cls) => cls.role === 'STUDENT' && cls.schoolId === schoolId);
  const pieces = [...(existing?.items ?? []), ...items.filter((item) => !existing?.items?.some((other) => other.id === item.id))];
  const audiences = collectionAudiences(caps.data?.maxVisibility ?? 'STUDENT_TEACHER');

  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TextField label={t('mobile.portfolio.collections.form.name')} value={draft.title} maxLength={COLLECTION_LIMITS.title} onChangeText={(title) => set({ title })} />
      <TextField label={t('mobile.portfolio.item.description')} value={draft.description} maxLength={COLLECTION_LIMITS.description} multiline onChangeText={(description) => set({ description })} />
      <Chips
        accessibilityLabel={t('mobile.portfolio.collections.form.kind')}
        value={draft.collectionType}
        onChange={(collectionType) => set({ collectionType })}
        chips={COLLECTION_TYPES.map((value) => ({ value, label: t(COLLECTION_TYPE_LABEL[value]) }))}
      />
      {myClasses.length > 0 ? (
        <View style={{ gap: spacing[1] }}>
          <Text variant="label">{t('mobile.portfolio.collections.form.class')}</Text>
          <Chips accessibilityLabel={t('mobile.portfolio.collections.form.class')} value={draft.classId ?? ''} onChange={(classId) => set({ classId })} chips={myClasses.map((cls) => ({ value: cls.id, label: cls.name }))} />
        </View>
      ) : null}
      <View style={{ gap: spacing[1] }}>
        <Text variant="label">{t('mobile.portfolio.collections.form.audience')}</Text>
        <Chips accessibilityLabel={t('mobile.portfolio.collections.form.audience')} value={draft.visibility} onChange={(visibility) => set({ visibility })} chips={audiences.map((value) => ({ value, label: t(VISIBILITY_LABEL[value]) }))} />
      </View>
      <View style={{ gap: spacing[2] }}>
        <Text variant="label">{t('mobile.portfolio.collections.form.pieces', { count: draft.itemIds.length, max: COLLECTION_LIMITS.items })}</Text>
        <Text variant="caption">{t('mobile.portfolio.collections.form.piecesHint')}</Text>
        {pieces.map((item) => {
          const position = draft.itemIds.indexOf(item.id);
          const title = item.title?.trim() || t('mobile.portfolio.untitled');
          return (
            <Pressable
              key={item.id}
              accessibilityRole="checkbox"
              accessibilityState={{ checked: position >= 0 }}
              accessibilityLabel={title}
              onPress={() => set({ itemIds: toggleItem(draft.itemIds, item.id) })}
              style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget, padding: spacing[3], borderRadius: radii.lg, borderWidth: 1, borderColor: position >= 0 ? colors.primary : colors.border }}>
              <SymbolView
                name={position >= 0 ? { ios: 'checkmark.circle.fill', android: 'check_circle', web: 'check_circle' } : { ios: 'circle', android: 'radio_button_unchecked', web: 'radio_button_unchecked' }}
                size={22}
                tintColor={position >= 0 ? colors.brand : colors.mutedForeground}
              />
              <Text style={{ flex: 1 }}>{position >= 0 ? `${position + 1}. ${title}` : title}</Text>
            </Pressable>
          );
        })}
        {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.portfolio.collections.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
      </View>
      {problem ? <ProblemBanner error={problem} fallbackTitle={t('mobile.portfolio.item.actionFailedTitle')} fallbackBody={t('mobile.portfolio.item.actionFailedBody')} /> : null}
      <Button label={t('mobile.portfolio.collections.form.save')} loading={busy} disabled={!draft.title.trim() || (!!existing && !dirty)} onPress={() => void save()} />
    </Screen>
  );
}

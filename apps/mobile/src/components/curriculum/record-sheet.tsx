import { randomUUID } from 'expo-crypto';
import { useRef, useState } from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { BASIS_NOTE_MAX, LEVEL_LABEL, MASTERY_LEVELS, SEARCH_MIN, cleanNote, objectiveLine, pickText, recordProblem, searchTerm } from '@/lib/curriculum/model';
import { useObjectiveSearch, useRecordMastery } from '@/lib/curriculum/queries';
import { isMasteryDenied } from '@/lib/curriculum/state';
import type { MasteryLevel, Objective } from '@/lib/curriculum/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, SegmentedControl, Sheet, Text, TextField } from '../ui';

import { ObjectiveBrowser } from './objective-browser';

/**
 * A teacher records where one student stands on one objective: search and choose the objective, choose one of five levels and
 * add the reason if wanted (only teachers see it). Every refusal to record is the one fixed sentence (the API answers one code
 * for all of them and never says which rule applied). One `Idempotency-Key` per decision: a retry of the same decision reuses
 * it, a changed objective, level or note makes a new one. The sheet is mounted only while it is open, so nothing typed stays in
 * memory after it closes, and nothing goes anywhere but the one request.
 */
export function RecordSheet({
  schoolId,
  studentId,
  studentName,
  onClose,
  onSaved,
}: {
  schoolId: string;
  studentId: string;
  /** Shown in the title only (never in a route). */
  studentName?: string | undefined;
  onClose: () => void;
  onSaved: () => void;
}) {
  const t = useTranslations();
  const { colors, spacing, minTouchTarget, radiusRoles } = useAppTheme();
  const { locale } = usePreferences();
  const [mode, setMode] = useState<'search' | 'browse'>('search');
  const [typed, setTyped] = useState('');
  const [objective, setObjective] = useState<Objective | null>(null);
  const [level, setLevel] = useState<MasteryLevel | null>(null);
  const [note, setNote] = useState('');
  const [attempted, setAttempted] = useState(false);
  const key = useRef(randomUUID());
  const save = useRecordMastery(schoolId);
  const search = useObjectiveSearch(schoolId, objective || mode === 'browse' ? '' : typed);

  const problem = recordProblem({ objectiveId: objective?.id ?? null, level, note });
  const showProblem = attempted ? problem : null;

  /** A changed decision is a new decision: the old key is not reused for it. */
  function changed() {
    key.current = randomUUID();
    save.reset();
  }

  async function submit() {
    setAttempted(true);
    if (problem || !objective || !level) return;
    try {
      await save.mutateAsync({ studentId, objectiveId: objective.id, level, basisNote: cleanNote(note), idempotencyKey: key.current });
    } catch {
      // The failure is shown below from the mutation's own state, and the same key is kept for the retry.
      return;
    }
    key.current = randomUUID();
    onSaved();
    onClose();
  }

  const term = searchTerm(typed);
  const choice = (selected: boolean) => ({
    minHeight: minTouchTarget,
    justifyContent: 'center' as const,
    paddingHorizontal: spacing[4],
    paddingVertical: spacing[2],
    borderRadius: radiusRoles.card,
    borderWidth: 1,
    borderColor: selected ? colors.primary : colors.border,
    backgroundColor: selected ? colors.accent : colors.card,
  });

  return (
    <Sheet
      visible
      onClose={onClose}
      avoidKeyboard
      title={t('mobile.curriculum.record.title', { name: studentName ?? t('mobile.curriculum.record.thisStudent') })}
      footer={
        <>
          {save.isError ? (
            isMasteryDenied(save.error) ? (
              <Text accessibilityRole="alert" accessibilityLiveRegion="polite" tone="destructive">
                {t('mobile.curriculum.record.denied')}
              </Text>
            ) : (
              <ProblemBanner error={save.error} fallbackTitle={t('mobile.curriculum.record.failedTitle')} fallbackBody={t('mobile.curriculum.record.failedBody')} />
            )
          ) : null}
          <Button label={t('mobile.curriculum.record.submit')} loading={save.isPending} onPress={() => void submit()} />
          <Button variant="ghost" label={t('common.cancel')} onPress={onClose} />
        </>
      }>
      <Text>{t('mobile.curriculum.record.help')}</Text>

      <Text variant="label">{t('mobile.curriculum.record.objective')}</Text>
      {objective ? (
        <View style={{ ...choice(true), gap: spacing[1] }}>
          <ObjectiveText objective={objective} locale={locale} />
          <Button
            variant="ghost"
            fullWidth={false}
            label={t('mobile.curriculum.record.change')}
            onPress={() => {
              setObjective(null);
              changed();
            }}
          />
        </View>
      ) : (
        <View style={{ gap: spacing[2] }}>
          <SegmentedControl<'search' | 'browse'>
            accessibilityLabel={t('mobile.curriculum.record.modeLabel')}
            value={mode}
            onChange={setMode}
            options={[
              { value: 'search', label: t('mobile.curriculum.record.modeSearch') },
              { value: 'browse', label: t('mobile.curriculum.record.modeBrowse') },
            ]}
          />
          {mode === 'browse' ? (
            <ObjectiveBrowser
              schoolId={schoolId}
              onPick={(item) => {
                setObjective(item);
                changed();
              }}
            />
          ) : (
            <>
            <TextField
              label={t('mobile.curriculum.record.search')}
              hint={t('mobile.curriculum.record.searchHint', { min: SEARCH_MIN })}
              value={typed}
              onChangeText={setTyped}
              autoCapitalize="none"
              autoCorrect={false}
              autoComplete="off"
              returnKeyType="search"
            />
            {term === null ? (
              typed.trim() !== '' ? <Text variant="caption">{t('mobile.curriculum.record.searchShort', { min: SEARCH_MIN })}</Text> : null
            ) : search.isPending && search.fetchStatus !== 'idle' ? (
              <ActivityIndicator color={colors.primary} />
            ) : search.isError ? (
              <ProblemBanner error={search.error} fallbackTitle={t('mobile.curriculum.record.searchFailedTitle')} fallbackBody={t('mobile.curriculum.tryAgain')} onRetry={() => void search.refetch()} />
            ) : search.data && search.data.items.length === 0 ? (
              <Text variant="caption" accessibilityRole="alert">
                {t('mobile.curriculum.record.searchEmpty')}
              </Text>
            ) : (
              <View accessibilityRole="radiogroup" accessibilityLabel={t('mobile.curriculum.record.objective')} style={{ gap: spacing[2] }}>
                {(search.data?.items ?? []).map((item) => (
                  <Pressable
                    key={item.id}
                    accessibilityRole="radio"
                    accessibilityState={{ checked: false }}
                    accessibilityLabel={[item.code, pickText(item.description, locale)].filter(Boolean).join('. ')}
                    onPress={() => {
                      setObjective(item);
                      changed();
                    }}
                    style={choice(false)}>
                    <ObjectiveText objective={item} locale={locale} />
                  </Pressable>
                ))}
              </View>
            )}
            </>
          )}
        </View>
      )}
      {showProblem === 'objective' ? (
        <Text accessibilityRole="alert" tone="destructive">
          {t('mobile.curriculum.record.objectiveRequired')}
        </Text>
      ) : null}

      <Text variant="label">{t('mobile.curriculum.record.level')}</Text>
      <View accessibilityRole="radiogroup" accessibilityLabel={t('mobile.curriculum.record.level')} style={{ gap: spacing[2] }}>
        {MASTERY_LEVELS.map((value) => {
          const selected = level === value;
          return (
            <Pressable
              key={value}
              accessibilityRole="radio"
              accessibilityState={{ checked: selected }}
              accessibilityLabel={t(LEVEL_LABEL[value])}
              onPress={() => {
                setLevel(value);
                changed();
              }}
              style={choice(selected)}>
              <Text variant="label" style={{ color: selected ? colors.accentForeground : colors.foreground }}>
                {t(LEVEL_LABEL[value])}
              </Text>
            </Pressable>
          );
        })}
      </View>
      {showProblem === 'level' ? (
        <Text accessibilityRole="alert" tone="destructive">
          {t('mobile.curriculum.record.levelRequired')}
        </Text>
      ) : null}

      <TextField
        label={t('mobile.curriculum.record.note')}
        hint={t('mobile.curriculum.record.noteHint', { count: [...note.trim()].length, max: BASIS_NOTE_MAX })}
        error={showProblem === 'note' ? t('mobile.curriculum.record.noteTooLong') : undefined}
        value={note}
        onChangeText={(text) => {
          setNote(text);
          changed();
        }}
        multiline
        textAlignVertical="top"
        autoCapitalize="sentences"
        style={{ minHeight: 88 }}
      />
    </Sheet>
  );
}

function ObjectiveText({ objective, locale }: { objective: Objective; locale: string }) {
  const { code, text } = objectiveLine(objective, locale);
  const topic = pickText(objective.topicTitle, locale);
  return (
    <View style={{ gap: 2 }}>
      {code ? <Text variant="caption">{code}</Text> : null}
      <Text variant="label">{text}</Text>
      {topic ? <Text variant="caption">{topic}</Text> : null}
    </View>
  );
}

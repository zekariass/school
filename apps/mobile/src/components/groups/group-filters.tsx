import { useState, type ReactNode } from 'react';
import { Pressable, Switch, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ALL_AGE_GROUPS } from '@/lib/groups/types';
import { EMPTY_GROUP_FILTERS, activeGroupFilters, groupFilterProblems, toGroupParams, type GroupFilterDraft } from '@/lib/groups/rules';
import type { GroupSearchParams } from '@/lib/groups/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { AGE_LABEL } from '@/lib/tutor-directory/labels';
import { TIME_MARKS, dayName, localName, type Currency } from '@/lib/tutor-directory/model';
import { useCurriculum } from '@/lib/tutor-directory/queries';
import { FILTER_PROBLEM_LABEL, MEDIA_LABEL } from '@/lib/tutoring/labels';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ChoiceField } from '../tutor-directory/choice-field';
import { ChipSelect } from '../tutoring/chips';
import { Button, Card, Sheet, Text, TextField } from '../ui';

/**
 * The search words and the filter sheet of the group classes: subject, level, who the class is for (adults or one children's age
 * group), classroom video or audio, price, day and time, and only classes with places left. What is typed lives in the screen's state
 * only (never a route or storage), and a search is sent only by a button or a subject chip: searches are counted by the API.
 */
export function GroupFilters({
  draft,
  onDraft,
  currency,
  onSearch,
}: {
  draft: GroupFilterDraft;
  onDraft: (draft: GroupFilterDraft) => void;
  currency: Currency | undefined;
  onSearch: (params: GroupSearchParams, draft: GroupFilterDraft) => void;
}) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [open, setOpen] = useState(false);
  const [tried, setTried] = useState(false);
  const problems = groupFilterProblems(draft, currency);
  const count = activeGroupFilters(draft);
  const set = (patch: Partial<GroupFilterDraft>) => onDraft({ ...draft, ...patch });

  function search() {
    setTried(true);
    if (problems.q || problems.price || problems.time) {
      if (problems.price || problems.time) setOpen(true);
      return;
    }
    setOpen(false);
    onSearch(toGroupParams(draft, currency), draft);
  }

  function reset() {
    setTried(false);
    setOpen(false);
    onDraft(EMPTY_GROUP_FILTERS);
    onSearch({}, EMPTY_GROUP_FILTERS);
  }

  return (
    <Card>
      <TextField
        label={t('mobile.groups.list.words')}
        hint={t('mobile.groups.list.wordsHint')}
        error={tried && problems.q ? t(FILTER_PROBLEM_LABEL[problems.q]) : undefined}
        value={draft.q}
        onChangeText={(q) => set({ q })}
        autoCorrect={false}
        autoComplete="off"
        returnKeyType="search"
        onSubmitEditing={search}
      />
      <Button label={t('mobile.groups.list.search')} onPress={search} />
      <View style={{ flexDirection: 'row', gap: spacing[2] }}>
        <View style={{ flex: 1 }}>
          <Button variant="ghost" label={count > 0 ? t('mobile.groups.list.filtersCount', { count }) : t('mobile.groups.list.filters')} accessibilityState={{ expanded: open }} onPress={() => setOpen(true)} />
        </View>
        {count > 0 || draft.q ? (
          <View style={{ flex: 1 }}>
            <Button variant="ghost" label={t('mobile.groups.list.reset')} onPress={reset} />
          </View>
        ) : null}
      </View>
      {open ? (
        <Sheet
          visible
          avoidKeyboard
          title={t('mobile.groups.filters.title')}
          onClose={() => setOpen(false)}
          footer={
            <>
              <Button label={t('mobile.groups.filters.apply')} onPress={search} />
              <Button variant="ghost" label={t('mobile.groups.list.reset')} onPress={reset} />
            </>
          }>
          <Fields draft={draft} set={set} currency={currency} problems={tried ? problems : {}} />
        </Sheet>
      ) : null}
    </Card>
  );
}

function Group({ title, children }: { title: string; children: ReactNode }) {
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[2] }}>
      <Text variant="label">{title}</Text>
      {children}
    </View>
  );
}

function Fields({ draft, set, currency, problems }: { draft: GroupFilterDraft; set: (patch: Partial<GroupFilterDraft>) => void; currency: Currency | undefined; problems: ReturnType<typeof groupFilterProblems> }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing, minTouchTarget } = useAppTheme();
  const times = TIME_MARKS.map((mark) => ({ value: mark, label: mark }));
  const curriculum = useCurriculum();
  const subjects = (curriculum.data?.subjects ?? []).flatMap((subject) => (subject.id ? [{ value: subject.id, label: localName(subject.name, locale) || subject.code || subject.id, versionId: subject.versionId }] : []));
  const version = subjects.find((subject) => subject.value === draft.subjectId)?.versionId;
  const levels = (curriculum.data?.levels ?? [])
    .filter((level) => !version || level.versionId === version)
    .sort((a, b) => (a.sequence ?? 0) - (b.sequence ?? 0))
    .flatMap((level) => (level.id ? [{ value: level.id, label: localName(level.name, locale) || level.code || level.id }] : []));

  return (
    <View style={{ gap: spacing[4] }}>
      {levels.length > 0 ? <ChoiceField label={t('tutorDirectory.filters.level')} value={draft.levelId} options={levels} onChange={(levelId) => set({ levelId })} /> : null}
      {subjects.length > 0 ? <ChoiceField label={t('tutorDirectory.filters.subject')} value={draft.subjectId} options={subjects} onChange={(subjectId) => set({ subjectId, levelId: '' })} /> : null}

      <Group title={t('mobile.groups.filters.who')}>
        <ChipSelect
          accessibilityLabel={t('mobile.groups.filters.who')}
          clearable
          options={ALL_AGE_GROUPS.map((group) => ({ value: group, label: t(AGE_LABEL[group]) }))}
          selected={draft.ageGroup ? [draft.ageGroup] : []}
          onChange={([group]) => set({ ageGroup: group ?? '' })}
        />
        <Text variant="caption">{t('mobile.groups.filters.whoNote')}</Text>
      </Group>

      <Pressable
        accessibilityRole="switch"
        accessibilityLabel={t('mobile.groups.home.filter.atHome')}
        accessibilityState={{ checked: draft.atHome }}
        onPress={() => set({ atHome: !draft.atHome, mediaFormat: '' })}
        style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget }}>
        <View style={{ flex: 1, gap: 2 }}>
          <Text>{t('mobile.groups.home.filter.atHome')}</Text>
          <Text variant="caption">{t('mobile.groups.home.filter.note')}</Text>
        </View>
        <View pointerEvents="none" accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <Switch accessibilityLabel={t('mobile.groups.home.filter.atHome')} value={draft.atHome} trackColor={{ true: colors.primary, false: colors.border }} />
        </View>
      </Pressable>

      {draft.atHome ? null : (
      <Group title={t('mobile.groups.filters.classroom')}>
        <ChipSelect
          accessibilityLabel={t('mobile.groups.filters.classroom')}
          clearable
          options={(['VIDEO', 'AUDIO'] as const).map((format) => ({ value: format, label: t(MEDIA_LABEL[format]) }))}
          selected={draft.mediaFormat ? [draft.mediaFormat] : []}
          onChange={([format]) => set({ mediaFormat: format ?? '' })}
        />
      </Group>
      )}

      {currency && !draft.atHome ? (
        <Group title={t('mobile.groups.filters.price')}>
          <TextField
            label={t('mobile.tutoring.filters.minPrice', { currency: currency.code })}
            error={problems.price ? t(FILTER_PROBLEM_LABEL[problems.price]) : undefined}
            keyboardType="decimal-pad"
            value={draft.minPrice}
            onChangeText={(minPrice) => set({ minPrice })}
          />
          <TextField label={t('mobile.tutoring.filters.maxPrice', { currency: currency.code })} keyboardType="decimal-pad" value={draft.maxPrice} onChangeText={(maxPrice) => set({ maxPrice })} />
          <Text variant="caption">{t('mobile.groups.filters.priceNote')}</Text>
        </Group>
      ) : null}

      <Group title={t('mobile.groups.filters.when')}>
        <ChoiceField label={t('tutorDirectory.filters.day')} value={draft.day} options={[1, 2, 3, 4, 5, 6, 7].map((day) => ({ value: String(day), label: dayName(day, locale) }))} onChange={(day) => set({ day })} />
        <ChoiceField label={t('mobile.tutoring.filters.timeFrom')} value={draft.timeFrom} options={times} onChange={(timeFrom) => set({ timeFrom })} />
        <ChoiceField label={t('mobile.tutoring.filters.timeTo')} value={draft.timeTo} options={times} onChange={(timeTo) => set({ timeTo })} />
        {problems.time ? (
          <Text variant="caption" tone="destructive" accessibilityRole="alert">
            {t(FILTER_PROBLEM_LABEL[problems.time])}
          </Text>
        ) : (
          <Text variant="caption">{t('mobile.groups.filters.timeNote')}</Text>
        )}
      </Group>

      <Pressable
        accessibilityRole="switch"
        accessibilityLabel={t('mobile.groups.filters.seats')}
        accessibilityState={{ checked: draft.seatsAvailable }}
        onPress={() => set({ seatsAvailable: !draft.seatsAvailable })}
        style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget }}>
        <Text style={{ flex: 1 }}>{t('mobile.groups.filters.seats')}</Text>
        <View pointerEvents="none" accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <Switch accessibilityLabel={t('mobile.groups.filters.seats')} value={draft.seatsAvailable} trackColor={{ true: colors.primary, false: colors.border }} />
        </View>
      </Pressable>
    </View>
  );
}

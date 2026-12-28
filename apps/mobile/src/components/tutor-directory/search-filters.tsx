import { useState, type ComponentRef, type ReactNode, type Ref } from 'react';
import { SymbolView } from 'expo-symbols';
import { Pressable, Switch, TextInput, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { languageLabel } from '@school/i18n';

import { INPUT_FONT_SCALE_CAP } from '@/lib/a11y/font-scale';
import { useAnnounce } from '@/lib/a11y/use-announce';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { AGE_LABEL } from '@/lib/tutor-directory/labels';
import { activeFilterKeys, clearFilter, sectionCounts, type FilterKey } from '@/lib/tutor-directory/filter-chips';
import {
  EMPTY_FILTERS,
  TIME_MARKS,
  dayName,
  filterProblems,
  levelAfterSubjectChange,
  localName,
  toSearchParams,
  type Currency,
  type FilterDraft,
  type SearchParams,
} from '@/lib/tutor-directory/model';
import { useAreas, useCurriculum, useLanguages } from '@/lib/tutor-directory/queries';
import { AGE_GROUPS, DELIVERY_LABEL, FILTER_PROBLEM_LABEL, MEDIA_LABEL, TEACHING_LABEL } from '@/lib/tutoring/labels';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ChipSelect } from '../tutoring/chips';
import { FilterSection } from '../tutoring/filter-section';
import { ActiveFilters, RemovableChip } from '../tutoring/removable-chip';
import { Button, ButtonRow, SectionLabel, Sheet, Text, TextField } from '../ui';

import { ChoiceField } from './choice-field';

interface AreaStep {
  id: string;
  label: string;
}

/**
 * The search bar and the filter sheet. One row: the words field (a search icon at its end) and a round Filters button that shows
 * how many filters are set; "Clear filters" appears under it only when something is set. What is typed lives in this component's
 * state only (never a route or storage), and a search is sent only by an action of the person (the keyboard's Search key or the
 * search icon): searches are counted by the API. The filters open in a sheet (the phone's version of the web's left column) and
 * are applied together with "Show tutors".
 */
export function SearchFilters({
  currency,
  lengths,
  onSearch,
  inputRef,
}: {
  currency: Currency | undefined;
  lengths: readonly number[];
  onSearch: (params: SearchParams) => void;
  /** The words field, so the hero's button can put the person in it. */
  inputRef?: Ref<ComponentRef<typeof TextInput>>;
}) {
  const t = useTranslations();
  const { colors, radiusRoles, controlHeights, borderWidths, spacing, minTouchTarget, text } = useAppTheme();
  const [draft, setDraft] = useState<FilterDraft>(EMPTY_FILTERS);
  const [areaPath, setAreaPath] = useState<AreaStep[]>([]);
  const [open, setOpen] = useState(false);
  const [tried, setTried] = useState(false);
  // What the results on screen were asked with: the chips under the bar show this, not the edits still open in the sheet.
  const [applied, setApplied] = useState<{ draft: FilterDraft; areaPath: AreaStep[] } | null>(null);
  const problems = filterProblems(draft, currency);
  const count = activeFilterKeys(draft, areaPath.length > 0).length;
  const set = (patch: Partial<FilterDraft>) => setDraft((current) => ({ ...current, ...patch }));
  const error = tried && problems.q ? t(FILTER_PROBLEM_LABEL[problems.q]) : undefined;
  useAnnounce(error);

  function search() {
    setTried(true);
    if (problems.q || problems.price || problems.time) {
      if (problems.price || problems.time) setOpen(true);
      return;
    }
    setOpen(false);
    setApplied({ draft, areaPath });
    onSearch(toSearchParams(draft, areaPath.at(-1)?.id, currency));
  }

  function reset() {
    setDraft(EMPTY_FILTERS);
    setAreaPath([]);
    setApplied(null);
    setTried(false);
    setOpen(false);
    onSearch({});
  }

  /** A chip's cross: that filter off, the rest as they were when the results were asked for, and ask again. */
  function remove(key: FilterKey) {
    if (!applied) return;
    const nextDraft = { ...applied.draft, ...clearFilter(key) };
    // An area belongs to home lessons: it goes with them.
    const nextArea = key === 'area' || key === 'delivery' ? [] : applied.areaPath;
    setDraft(nextDraft);
    setAreaPath(nextArea);
    setApplied({ draft: nextDraft, areaPath: nextArea });
    onSearch(toSearchParams(nextDraft, nextArea.at(-1)?.id, currency));
  }

  return (
    <View style={{ gap: spacing[2] }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
        <View
          style={{
            flex: 1,
            minHeight: controlHeights.primary,
            flexDirection: 'row',
            alignItems: 'center',
            borderRadius: radiusRoles.button,
            borderWidth: error ? borderWidths.focus : borderWidths.control,
            borderColor: error ? colors.destructive : colors.input,
            backgroundColor: colors.raised,
            paddingStart: spacing[4],
          }}>
          <TextInput
            ref={inputRef}
            accessibilityLabel={t('mobile.tutoring.find.words')}
            accessibilityHint={t('mobile.tutoring.find.wordsHint')}
            placeholder={t('mobile.tutoring.find.placeholder')}
            placeholderTextColor={colors.tertiaryForeground}
            selectionColor={colors.primary}
            maxFontSizeMultiplier={INPUT_FONT_SCALE_CAP}
            value={draft.q}
            onChangeText={(q) => set({ q })}
            autoCorrect={false}
            autoComplete="off"
            returnKeyType="search"
            onSubmitEditing={search}
            style={{ ...text('body'), flex: 1, color: colors.foreground, paddingVertical: spacing[2], lineHeight: undefined }}
          />
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t('mobile.tutoring.find.search')}
            onPress={search}
            hitSlop={4}
            style={{ width: minTouchTarget, height: minTouchTarget, alignItems: 'center', justifyContent: 'center' }}>
            <SymbolView name={{ ios: 'magnifyingglass', android: 'search', web: 'search' }} size={20} tintColor={colors.brand} />
          </Pressable>
        </View>
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={count > 0 ? t('mobile.tutoring.find.filtersCount', { count }) : t('mobile.tutoring.find.filters')}
          accessibilityState={{ expanded: open }}
          onPress={() => setOpen(true)}
          hitSlop={4}
          style={{
            width: controlHeights.primary,
            height: controlHeights.primary,
            borderRadius: radiusRoles.button,
            alignItems: 'center',
            justifyContent: 'center',
            borderWidth: count > 0 ? borderWidths.focus : borderWidths.control,
            borderColor: count > 0 ? colors.primary : colors.input,
            backgroundColor: count > 0 ? colors.primarySoft : colors.raised,
          }}>
          <SymbolView
            name={{ ios: 'slider.horizontal.3', android: 'tune', web: 'tune' }}
            size={22}
            tintColor={colors.brand}
          />
          {count > 0 ? (
            <View
              accessibilityElementsHidden
              importantForAccessibility="no-hide-descendants"
              style={{ position: 'absolute', top: -2, end: -2, minWidth: 20, height: 20, borderRadius: 10, paddingHorizontal: 4, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primary }}>
              <Text variant="caption" dense style={{ color: colors.primaryForeground, fontSize: 12, lineHeight: 16 }}>
                {count}
              </Text>
            </View>
          ) : null}
        </Pressable>
      </View>
      {error ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert">
          {error}
        </Text>
      ) : null}
      {applied && activeFilterKeys(applied.draft, applied.areaPath.length > 0).length > 0 ? (
        <ActiveChips draft={applied.draft} areaPath={applied.areaPath} currency={currency} onRemove={remove} onReset={reset} />
      ) : draft.q ? (
        <Pressable accessibilityRole="button" accessibilityLabel={t('mobile.tutoring.filters.reset')} onPress={reset} hitSlop={6} style={{ alignSelf: 'flex-start', minHeight: 32, justifyContent: 'center' }}>
          <Text variant="label" tone="primary">
            {t('mobile.tutoring.filters.reset')}
          </Text>
        </Pressable>
      ) : null}
      {open ? (
        <Sheet
          visible
          avoidKeyboard
          title={t('mobile.tutoring.filters.title')}
          onClose={() => setOpen(false)}
          footer={
            <ButtonRow gap={spacing[3]}>
              <Button variant="secondary" label={t('mobile.tutoring.filters.reset')} onPress={reset} />
              <Button label={t('mobile.tutoring.filters.apply')} onPress={search} />
            </ButtonRow>
          }>
          <FilterFields draft={draft} set={set} areaPath={areaPath} onArea={setAreaPath} currency={currency} lengths={lengths} problems={tried ? problems : {}} counts={sectionCounts(draft, areaPath.length > 0)} />
        </Sheet>
      ) : null}
    </View>
  );
}

function FilterFields({
  draft,
  set,
  areaPath,
  onArea,
  currency,
  lengths,
  problems,
  counts,
}: {
  draft: FilterDraft;
  set: (patch: Partial<FilterDraft>) => void;
  areaPath: readonly AreaStep[];
  onArea: (path: AreaStep[]) => void;
  currency: Currency | undefined;
  lengths: readonly number[];
  problems: ReturnType<typeof filterProblems>;
  counts: ReturnType<typeof sectionCounts>;
}) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing, minTouchTarget } = useAppTheme();
  const times = TIME_MARKS.map((mark) => ({ value: mark, label: mark }));

  return (
    <View style={{ gap: spacing[3] }}>
      <CurriculumSection draft={draft} set={set} count={counts.curriculum ?? 0} />

      <FilterSection title={t('mobile.tutoring.filters.lessons')} count={counts.lessons ?? 0} startOpen>
        <Group title={t('mobile.tutoring.filters.delivery')}>
          <ChipSelect
            accessibilityLabel={t('mobile.tutoring.filters.delivery')}
            clearable
            options={(['ONLINE', 'HOME'] as const).map((mode) => ({ value: mode, label: t(DELIVERY_LABEL[mode]) }))}
            selected={draft.deliveryMode ? [draft.deliveryMode] : []}
            onChange={([mode]) => set({ deliveryMode: mode ?? '', ...(mode === 'HOME' ? { mediaFormat: '' as const } : {}) })}
          />
          {draft.deliveryMode === 'HOME' ? <AreaLevel depth={0} path={areaPath} onChange={onArea} /> : null}
        </Group>

        {draft.deliveryMode !== 'HOME' ? (
          <Group title={t('mobile.tutoring.filters.classroom')}>
            <ChipSelect
              accessibilityLabel={t('mobile.tutoring.filters.classroom')}
              clearable
              options={(['VIDEO', 'AUDIO'] as const).map((format) => ({ value: format, label: t(MEDIA_LABEL[format]) }))}
              selected={draft.mediaFormat ? [draft.mediaFormat] : []}
              onChange={([format]) => set({ mediaFormat: format ?? '' })}
            />
          </Group>
        ) : null}

        <Group title={t('mobile.tutoring.filters.teaching')}>
          <ChipSelect
            accessibilityLabel={t('mobile.tutoring.filters.teaching')}
            clearable
            options={(['INDIVIDUAL', 'GROUP'] as const).map((kind) => ({ value: kind, label: t(TEACHING_LABEL[kind]) }))}
            selected={draft.teachingType ? [draft.teachingType] : []}
            onChange={([kind]) => set({ teachingType: kind ?? '' })}
          />
          {draft.teachingType === 'GROUP' ? <Text variant="caption">{t('mobile.tutoring.filters.teachingGroupNote')}</Text> : null}
        </Group>

        {lengths.length > 0 ? (
          <Group title={t('mobile.tutoring.filters.length')}>
            <ChipSelect
              accessibilityLabel={t('mobile.tutoring.filters.length')}
              clearable
              options={lengths.map((minutes) => ({ value: String(minutes), label: t('mobile.tutoring.filters.lengthMinutes', { minutes }) }))}
              selected={draft.duration ? [draft.duration] : []}
              onChange={([minutes]) => set({ duration: minutes ?? '' })}
            />
          </Group>
        ) : null}
      </FilterSection>

      {currency ? (
        <FilterSection title={t('mobile.tutoring.filters.price')} count={counts.price ?? 0} forceOpen={!!problems.price}>
          <TextField
            label={t('mobile.tutoring.filters.minPrice', { currency: currency.code })}
            error={problems.price ? t(FILTER_PROBLEM_LABEL[problems.price]) : undefined}
            keyboardType="decimal-pad"
            value={draft.minPrice}
            onChangeText={(minPrice) => set({ minPrice })}
          />
          <TextField label={t('mobile.tutoring.filters.maxPrice', { currency: currency.code })} keyboardType="decimal-pad" value={draft.maxPrice} onChangeText={(maxPrice) => set({ maxPrice })} />
          <Text variant="caption">{t('mobile.tutoring.filters.priceNote')}</Text>
        </FilterSection>
      ) : null}

      <FilterSection title={t('mobile.tutoring.filters.when')} count={counts.when ?? 0} forceOpen={!!problems.time}>
        <ChoiceField
          label={t('tutorDirectory.filters.day')}
          value={draft.day}
          options={[1, 2, 3, 4, 5, 6, 7].map((day) => ({ value: String(day), label: dayName(day, locale) }))}
          onChange={(day) => set({ day })}
        />
        <ChoiceField label={t('mobile.tutoring.filters.timeFrom')} value={draft.timeFrom} options={times} onChange={(timeFrom) => set({ timeFrom })} />
        <ChoiceField label={t('mobile.tutoring.filters.timeTo')} value={draft.timeTo} options={times} onChange={(timeTo) => set({ timeTo })} />
        {problems.time ? (
          <Text variant="caption" tone="destructive" accessibilityRole="alert">
            {t(FILTER_PROBLEM_LABEL[problems.time])}
          </Text>
        ) : (
          <Text variant="caption">{t('mobile.tutoring.filters.timeNote')}</Text>
        )}
      </FilterSection>

      <FilterSection title={t('mobile.tutoring.filters.more')} count={counts.more ?? 0}>
        <Group title={t('tutorDirectory.filters.age')}>
          <ChipSelect
            accessibilityLabel={t('tutorDirectory.filters.age')}
            clearable
            options={AGE_GROUPS.map((group) => ({ value: group, label: t(AGE_LABEL[group]) }))}
            selected={draft.ageGroup ? [draft.ageGroup] : []}
            onChange={([group]) => set({ ageGroup: group ?? '' })}
          />
        </Group>

        <LanguageField value={draft.language} onChange={(language) => set({ language })} />

        <Pressable
          accessibilityRole="switch"
          accessibilityLabel={t('tutorDirectory.filters.acceptingOnly')}
          accessibilityState={{ checked: draft.acceptingOnly }}
          onPress={() => set({ acceptingOnly: !draft.acceptingOnly })}
          style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget }}>
          <Text style={{ flex: 1 }}>{t('tutorDirectory.filters.acceptingOnly')}</Text>
          <View pointerEvents="none" accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
            <Switch accessibilityLabel={t('tutorDirectory.filters.acceptingOnly')} value={draft.acceptingOnly} trackColor={{ true: colors.primary, false: colors.border }} />
          </View>
        </Pressable>
      </FilterSection>
    </View>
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

/** Subject and level: the section the sheet opens with. Asked only when the sheet is open (low data). */
function CurriculumSection({ draft, set, count }: { draft: FilterDraft; set: (patch: Partial<FilterDraft>) => void; count: number }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const curriculum = useCurriculum();
  const subjects = (curriculum.data?.subjects ?? []).flatMap((s) => (s.id ? [{ value: s.id, label: localName(s.name, locale) || s.code || s.id, versionId: s.versionId }] : []));
  const version = subjects.find((s) => s.value === draft.subjectId)?.versionId;
  const levels = (curriculum.data?.levels ?? [])
    .filter((level) => !version || level.versionId === version)
    .sort((a, b) => (a.sequence ?? 0) - (b.sequence ?? 0))
    .flatMap((l) => (l.id ? [{ value: l.id, label: localName(l.name, locale) || l.code || l.id }] : []));
  if (subjects.length === 0 && levels.length === 0) return null;
  return (
    <FilterSection title={t('mobile.tutoring.filters.curriculum')} count={count} startOpen>
      {subjects.length > 0 ? (
        <ChoiceField
          label={t('tutorDirectory.filters.subject')}
          value={draft.subjectId}
          options={subjects}
          onChange={(subjectId) =>
            set({ subjectId, levelId: levelAfterSubjectChange(curriculum.data?.levels, draft.levelId, subjects.find((s) => s.value === subjectId)?.versionId) })
          }
        />
      ) : null}
      {levels.length > 0 ? <ChoiceField label={t('tutorDirectory.filters.level')} value={draft.levelId} options={levels} onChange={(levelId) => set({ levelId })} /> : null}
    </FilterSection>
  );
}

function LanguageField({ value, onChange }: { value: string; onChange: (code: string) => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const languages = useLanguages();
  return (
    <ChoiceField
      label={t('tutorDirectory.filters.language')}
      value={value}
      options={(languages.data ?? []).map((language) => ({ value: language.code, label: languageLabel(language.code, locale) }))}
      onChange={onChange}
    />
  );
}

/** An area of the person's country, chosen level by level (the API decides the country). Never an address. */
function AreaLevel({ depth, path, onChange }: { depth: number; path: readonly AreaStep[]; onChange: (path: AreaStep[]) => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const areas = useAreas(depth === 0 ? undefined : path[depth - 1]?.id);
  const options = (areas.data?.areas ?? []).flatMap((area) => (area.id ? [{ value: area.id, label: localName(area.name, locale) || area.code || area.id }] : []));
  if (areas.isError) return <Button variant="ghost" label={t('tutorDirectory.area.loadFailed')} onPress={() => void areas.refetch()} />;
  if (options.length === 0) return null;
  const chosen = path[depth];
  return (
    <>
      <ChoiceField
        label={depth === 0 ? t('tutorDirectory.area.area') : t('tutorDirectory.area.within', { name: path[depth - 1]?.label ?? '' })}
        value={chosen?.id ?? ''}
        noneLabel={depth === 0 ? undefined : t('tutorDirectory.area.all')}
        options={options}
        onChange={(id) => {
          const option = options.find((o) => o.value === id);
          onChange(option ? [...path.slice(0, depth), { id: option.value, label: option.label }] : path.slice(0, depth));
        }}
      />
      {chosen ? <AreaLevel depth={depth + 1} path={path} onChange={onChange} /> : null}
    </>
  );
}

/**
 * The filters the results were asked with, each a chip that takes itself off (and asks again), plus "Clear filters". Names of the
 * subject and level come from the curriculum reference data the sheet already loaded (cached); nothing here is typed text but the
 * price and the clock times, which are shown as the person set them.
 */
function ActiveChips({ draft, areaPath, currency, onRemove, onReset }: { draft: FilterDraft; areaPath: readonly AreaStep[]; currency: Currency | undefined; onRemove: (key: FilterKey) => void; onReset: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { locale } = usePreferences();
  const curriculum = useCurriculum();
  const keys = activeFilterKeys(draft, areaPath.length > 0);
  const nameOf = (list: readonly { id?: string | undefined; name?: Record<string, string> | undefined; code?: string | undefined }[] | undefined, id: string) => {
    const found = (list ?? []).find((item) => item.id === id);
    return found ? localName(found.name, locale) || found.code || id : id;
  };
  const label = (key: FilterKey): string => {
    switch (key) {
      case 'subject':
        return nameOf(curriculum.data?.subjects, draft.subjectId);
      case 'level':
        return nameOf(curriculum.data?.levels, draft.levelId);
      case 'age':
        return t(AGE_LABEL[draft.ageGroup as keyof typeof AGE_LABEL]);
      case 'delivery':
        return t(DELIVERY_LABEL[draft.deliveryMode as 'ONLINE' | 'HOME']);
      case 'area':
        return areaPath.at(-1)?.label ?? '';
      case 'media':
        return t(MEDIA_LABEL[draft.mediaFormat as 'VIDEO' | 'AUDIO']);
      case 'teaching':
        return t(TEACHING_LABEL[draft.teachingType as 'INDIVIDUAL' | 'GROUP']);
      case 'duration':
        return t('mobile.tutoring.filters.lengthMinutes', { minutes: draft.duration });
      case 'price':
        if (draft.minPrice.trim() && draft.maxPrice.trim()) return t('mobile.tutoring.chips.priceBetween', { min: draft.minPrice.trim(), max: draft.maxPrice.trim(), currency: currency?.code ?? '' });
        return draft.minPrice.trim() ? t('mobile.tutoring.chips.priceFrom', { min: draft.minPrice.trim(), currency: currency?.code ?? '' }) : t('mobile.tutoring.chips.priceTo', { max: draft.maxPrice.trim(), currency: currency?.code ?? '' });
      case 'day':
        return dayName(Number(draft.day), locale);
      case 'time':
        return t('mobile.tutoring.chips.time', { from: draft.timeFrom, to: draft.timeTo });
      case 'language':
        return languageLabel(draft.language, locale);
      case 'accepting':
        return t('tutorDirectory.filters.acceptingOnly');
    }
  };
  return (
    <View style={{ gap: spacing[2] }}>
      <SectionLabel label={t('mobile.tutoring.filters.active')} />
      <ActiveFilters label={t('mobile.tutoring.filters.active')}>
        {keys.map((key) => (
          <RemovableChip key={key} label={label(key)} onRemove={() => onRemove(key)} />
        ))}
      </ActiveFilters>
      <Pressable accessibilityRole="button" accessibilityLabel={t('mobile.tutoring.filters.reset')} onPress={onReset} hitSlop={6} style={{ alignSelf: 'flex-start', minHeight: 32, justifyContent: 'center' }}>
        <Text variant="label" tone="primary">
          {t('mobile.tutoring.filters.reset')}
        </Text>
      </Pressable>
    </View>
  );
}

import { useState } from 'react';
import { Pressable, Switch, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { languageLabel } from '@school/i18n';

import { usePreferences } from '@/lib/preferences/preferences-provider';
import { AGE_LABEL, MODE_LABEL, PROBLEM_LABEL, UNIT_LABEL } from '@/lib/tutor-directory/labels';
import { EMPTY_FILTERS, dayName, filterProblems, localName, toSearchParams, type Currency, type FilterDraft, type SearchParams } from '@/lib/tutor-directory/model';
import { useAreas, useCurriculum, useLanguages } from '@/lib/tutor-directory/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Text, TextField } from '../ui';

import { ChoiceField } from './choice-field';

interface AreaStep {
  id: string;
  label: string;
}

/**
 * The search form. What is typed lives in this component's state only (never a route or storage), and a search is sent only by
 * the button: searches are counted by the API.
 */
export function SearchFilters({ currency, onSearch }: { currency: Currency | undefined; onSearch: (params: SearchParams) => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing, minTouchTarget } = useAppTheme();
  const [draft, setDraft] = useState<FilterDraft>(EMPTY_FILTERS);
  const [areaPath, setAreaPath] = useState<AreaStep[]>([]);
  const [more, setMore] = useState(false);
  const [tried, setTried] = useState(false);
  const problems = filterProblems(draft, currency);
  const set = (patch: Partial<FilterDraft>) => setDraft((current) => ({ ...current, ...patch }));

  function search() {
    setTried(true);
    if (problems.q || problems.rate) {
      if (problems.rate) setMore(true);
      return;
    }
    onSearch(toSearchParams(draft, areaPath.at(-1)?.id, currency));
  }

  function reset() {
    setDraft(EMPTY_FILTERS);
    setAreaPath([]);
    setTried(false);
    onSearch({});
  }

  return (
    <Card>
      <TextField
        label={t('tutorDirectory.filters.words')}
        hint={t('tutorDirectory.filters.wordsHint')}
        error={tried && problems.q ? t(PROBLEM_LABEL[problems.q]) : undefined}
        value={draft.q}
        onChangeText={(q) => set({ q })}
        autoCorrect={false}
        autoComplete="off"
        returnKeyType="search"
        onSubmitEditing={search}
      />
      <ChoiceField
        label={t('tutorDirectory.filters.mode')}
        value={draft.mode}
        options={(['IN_PERSON', 'ONLINE'] as const).map((mode) => ({ value: mode, label: t(MODE_LABEL[mode]) }))}
        onChange={(mode) => set({ mode: mode as FilterDraft['mode'] })}
      />
      <AreaLevel depth={0} path={areaPath} onChange={setAreaPath} />
      <Button variant="ghost" label={t(more ? 'tutorDirectory.filters.fewer' : 'tutorDirectory.filters.more')} accessibilityState={{ expanded: more }} onPress={() => setMore((open) => !open)} />
      {more ? (
        <View style={{ gap: spacing[3] }}>
          <CurriculumFields draft={draft} set={set} />
          <LanguageField value={draft.language} onChange={(language) => set({ language })} />
          <ChoiceField
            label={t('tutorDirectory.filters.age')}
            value={draft.ageGroup}
            options={(['PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY', 'ADULT'] as const).map((group) => ({ value: group, label: t(AGE_LABEL[group]) }))}
            onChange={(ageGroup) => set({ ageGroup: ageGroup as FilterDraft['ageGroup'] })}
          />
          <ChoiceField
            label={t('tutorDirectory.filters.day')}
            value={draft.day}
            options={[1, 2, 3, 4, 5, 6, 7].map((day) => ({ value: String(day), label: dayName(day, locale) }))}
            onChange={(day) => set({ day })}
          />
          {currency ? (
            <>
              <TextField
                label={t('tutorDirectory.filters.minRate', { currency: currency.code })}
                error={tried && problems.rate ? t(PROBLEM_LABEL[problems.rate]) : undefined}
                keyboardType="decimal-pad"
                value={draft.minRate}
                onChangeText={(minRate) => set({ minRate })}
              />
              <TextField label={t('tutorDirectory.filters.maxRate', { currency: currency.code })} keyboardType="decimal-pad" value={draft.maxRate} onChangeText={(maxRate) => set({ maxRate })} />
            </>
          ) : null}
          <ChoiceField
            label={t('tutorDirectory.filters.rateUnit')}
            value={draft.rateUnit}
            options={(['HOUR', 'SESSION', 'WEEK', 'MONTH'] as const).map((unit) => ({ value: unit, label: t(UNIT_LABEL[unit]) }))}
            onChange={(rateUnit) => set({ rateUnit: rateUnit as FilterDraft['rateUnit'] })}
          />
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
        </View>
      ) : null}
      <Button label={t('tutorDirectory.filters.search')} onPress={search} />
      <Button variant="ghost" label={t('tutorDirectory.filters.reset')} onPress={reset} />
    </Card>
  );
}

/** Asked only when "More filters" is open (low data). */
function CurriculumFields({ draft, set }: { draft: FilterDraft; set: (patch: Partial<FilterDraft>) => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const curriculum = useCurriculum();
  const subjects = (curriculum.data?.subjects ?? []).flatMap((s) => (s.id ? [{ value: s.id, label: localName(s.name, locale) || s.code || s.id, versionId: s.versionId }] : []));
  const version = subjects.find((s) => s.value === draft.subjectId)?.versionId;
  const levels = (curriculum.data?.levels ?? [])
    .filter((level) => !version || level.versionId === version)
    .sort((a, b) => (a.sequence ?? 0) - (b.sequence ?? 0))
    .flatMap((l) => (l.id ? [{ value: l.id, label: localName(l.name, locale) || l.code || l.id }] : []));
  return (
    <>
      {subjects.length > 0 ? <ChoiceField label={t('tutorDirectory.filters.subject')} value={draft.subjectId} options={subjects} onChange={(subjectId) => set({ subjectId, levelId: '' })} /> : null}
      {levels.length > 0 ? <ChoiceField label={t('tutorDirectory.filters.level')} value={draft.levelId} options={levels} onChange={(levelId) => set({ levelId })} /> : null}
    </>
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

import { View } from 'react-native';
import { useLocale, useTranslations } from 'use-intl';

import { LIMITS, contentProblems, newRow, pickLabel, type ContentState, type SectionProblem } from '@/lib/lesson-plans/model';
import type { LessonPlanTemplateField } from '@/lib/lesson-plans/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Text, TextField } from '../ui';

const PROBLEM_KEY = {
  tooLong: 'mobile.lessonPlans.editor.tooLong',
  activityDescription: 'mobile.lessonPlans.editor.activityDescription',
  activityMinutes: 'mobile.lessonPlans.editor.activityMinutes',
  tooManyActivities: 'mobile.lessonPlans.editor.tooManyActivities',
} as const satisfies Record<SectionProblem, string>;

/**
 * The quick edit of a plan's sections, walking the format's fields in order: a text for TEXT and LONG_TEXT, rows of a
 * description and minutes for ACTIVITIES. What is typed lives in this component's state only (never a route, storage or a log) and
 * is never cut off while typing: the limits are said beside the field and checked when saving. `flagged` are the sections the API
 * named in a refusal.
 */
export function PlanEditor({
  fields,
  state,
  onChange,
  flagged,
  showProblems,
}: {
  fields: readonly LessonPlanTemplateField[];
  state: ContentState;
  onChange: (next: ContentState) => void;
  flagged: readonly string[];
  showProblems: boolean;
}) {
  const t = useTranslations();
  const locale = useLocale();
  const { spacing } = useAppTheme();
  const problems = contentProblems(fields, state);
  const setText = (key: string, value: string) => onChange({ ...state, texts: { ...state.texts, [key]: value } });
  const setRows = (key: string, rows: ContentState['activities'][string]) => onChange({ ...state, activities: { ...state.activities, [key]: rows } });

  return (
    <View style={{ gap: spacing[3] }}>
      {fields.map((field) => {
        const heading = pickLabel(field.label, locale);
        const label = field.required ? t('mobile.lessonPlans.requiredHeading', { heading }) : heading;
        const problem = showProblems ? problems[field.key] : undefined;
        const refused = flagged.includes(field.key) ? t('mobile.lessonPlans.editor.refused') : undefined;
        const error = problem ? t(PROBLEM_KEY[problem], { max: field.maxLength, activities: LIMITS.activities, min: LIMITS.minutesMin, top: LIMITS.minutesMax }) : refused;
        if (field.type === 'ACTIVITIES') {
          const rows = state.activities[field.key] ?? [];
          return (
            <Card key={field.key} style={{ gap: spacing[3] }}>
              <Text variant="label">{label}</Text>
              {rows.map((row, index) => (
                <View key={row.key} style={{ gap: spacing[2] }}>
                  <TextField
                    label={t('mobile.lessonPlans.editor.activity', { number: index + 1 })}
                    hint={t('mobile.lessonPlans.editor.activityHint', { max: field.maxLength })}
                    value={row.description}
                    onChangeText={(value) => setRows(field.key, rows.map((r) => (r.key === row.key ? { ...r, description: value } : r)))}
                    multiline
                    style={{ minHeight: 72, textAlignVertical: 'top' }}
                  />
                  <TextField
                    label={t('mobile.lessonPlans.editor.minutesLabel', { number: index + 1 })}
                    value={row.minutes}
                    onChangeText={(value) => setRows(field.key, rows.map((r) => (r.key === row.key ? { ...r, minutes: value.replace(/\D/g, '').slice(0, 4) } : r)))}
                    keyboardType="number-pad"
                  />
                  <Button
                    variant="ghost"
                    fullWidth={false}
                    label={t('mobile.lessonPlans.editor.removeActivity')}
                    accessibilityLabel={t('mobile.lessonPlans.editor.removeActivityNumber', { number: index + 1 })}
                    onPress={() => setRows(field.key, rows.filter((r) => r.key !== row.key))}
                  />
                </View>
              ))}
              {error ? (
                <Text tone="destructive" accessibilityLiveRegion="polite">
                  {error}
                </Text>
              ) : null}
              <Button
                variant="ghost"
                label={t('mobile.lessonPlans.editor.addActivity')}
                disabled={rows.length >= LIMITS.activities}
                onPress={() => setRows(field.key, [...rows, newRow()])}
              />
            </Card>
          );
        }
        return (
          <TextField
            key={field.key}
            label={label}
            hint={t('mobile.lessonPlans.editor.limit', { max: field.maxLength })}
            error={error}
            value={state.texts[field.key] ?? ''}
            onChangeText={(value) => setText(field.key, value)}
            multiline={field.type === 'LONG_TEXT'}
            style={field.type === 'LONG_TEXT' ? { minHeight: 120, textAlignVertical: 'top' } : undefined}
          />
        );
      })}
    </View>
  );
}

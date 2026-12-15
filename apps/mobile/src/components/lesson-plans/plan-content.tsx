import { View } from 'react-native';
import { useLocale, useTranslations } from 'use-intl';

import { activitiesOf, pickLabel, textOf, totalMinutes, type Content } from '@/lib/lesson-plans/model';
import type { LessonPlanTemplateField } from '@/lib/lesson-plans/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Card, Text } from '../ui';

/**
 * A plan's sections laid out from its format: the template's fields in the API's order, each with its heading in the person's
 * language. A format is data: nothing here knows a section. Text is shown as plain text (no links, no markup). A section with
 * nothing in it says so in a muted line, so a reader sees what the author left out.
 */
export function PlanContent({ fields, content, missing = [] }: { fields: readonly LessonPlanTemplateField[]; content: Content; missing?: readonly string[] }) {
  const t = useTranslations();
  const locale = useLocale();
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[3] }}>
      {fields.map((field) => {
        const heading = pickLabel(field.label, locale);
        const flagged = missing.includes(field.key);
        if (field.type === 'ACTIVITIES') {
          const rows = activitiesOf(content[field.key]);
          const total = totalMinutes(rows);
          return (
            <Card key={field.key} style={{ gap: spacing[2] }}>
              <Text variant="label">{field.required ? t('mobile.lessonPlans.requiredHeading', { heading }) : heading}</Text>
              {rows.length === 0 ? (
                <Text tone={flagged ? 'destructive' : 'muted'}>{t('mobile.lessonPlans.sectionEmpty')}</Text>
              ) : (
                <>
                  {rows.map((row, index) => (
                    <View key={index} style={{ flexDirection: 'row', gap: spacing[3] }}>
                      <Text style={{ flex: 1 }}>{row.description}</Text>
                      {row.minutes !== undefined ? <Text tone="muted">{t('mobile.lessonPlans.minutes', { minutes: row.minutes })}</Text> : null}
                    </View>
                  ))}
                  {total > 0 ? <Text variant="caption">{t('mobile.lessonPlans.totalMinutes', { minutes: total })}</Text> : null}
                </>
              )}
            </Card>
          );
        }
        const text = textOf(content[field.key]);
        return (
          <Card key={field.key} style={{ gap: spacing[2] }}>
            <Text variant="label">{field.required ? t('mobile.lessonPlans.requiredHeading', { heading }) : heading}</Text>
            {text ? <Text>{text}</Text> : <Text tone={flagged ? 'destructive' : 'muted'}>{t('mobile.lessonPlans.sectionEmpty')}</Text>}
          </Card>
        );
      })}
    </View>
  );
}

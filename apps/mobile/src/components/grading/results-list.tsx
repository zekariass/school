import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatCivilDate, useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { rankLines, resultKind, sent, subjectSections } from '@/lib/grading/family';
import { ASSESSMENT_TYPE_LABEL, PROMOTION_LABEL } from '@/lib/grading/labels';
import { usePeriodGrades, usePeriodResults, useResults } from '@/lib/grading/queries';
import { viewState } from '@/lib/grading/state';
import type { FamilyPeriodGrade, FamilyPeriodResult, FamilyResult } from '@/lib/grading/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Card, EmptyState, SectionLabel, Text } from '../ui';

import { NeedsConnection } from './needs-connection';

const ICON = { ios: 'graduationcap', android: 'school' } as const;

/**
 * What a student or a guardian reads of one child in one school: the period results across subjects, the published period
 * grades and the results of published assessments by subject. Shown exactly as the API sent it: nothing is filtered, summed,
 * averaged or ranked here (an average or a rank appears only when the API sent one). All text of teachers is plain text.
 * `studentId` is the child for a guardian and absent for a student reading their own.
 */
export function ResultsList({ schoolId, studentId }: { schoolId: string; studentId: string | undefined }) {
  const t = useTranslations();
  const { spacing, colors } = useAppTheme();
  const { query, results } = useResults(schoolId, studentId);
  const grades = usePeriodGrades(schoolId, studentId);
  const overall = usePeriodResults(schoolId, studentId);
  const timeZone = usePlaceOfSchool(schoolId)?.timeZone;

  // A refusal of any of the three reads (access ended, feature off) shows nothing of what was loaded before.
  const states = [viewState(query, results.length > 0), viewState(grades, (grades.data?.length ?? 0) > 0), viewState(overall, (overall.data?.length ?? 0) > 0)];
  const retryAll = () => void Promise.all([query.refetch(), grades.refetch(), overall.refetch()]);
  const failed = [query, grades, overall].find((candidate) => candidate.isError);
  const problem = failed ? (
    <ProblemBanner error={failed.error} fallbackTitle={t('family.grading.loadFailed')} fallbackBody={t('mobile.grading.tryAgain')} onRetry={retryAll} />
  ) : null;

  if (states.includes('off')) return <EmptyState icon={ICON} title={t('family.grading.title')} body={t('family.grading.off')} />;
  if (states.includes('gone')) return <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.grading.gone.title')} body={t('mobile.grading.gone.body')} />;

  const lines = grades.data ?? [];
  const summaries = overall.data ?? [];
  if (results.length === 0 && lines.length === 0 && summaries.length === 0) {
    if (states.includes('offline')) return <NeedsConnection onRetry={retryAll} />;
    // "Nothing published" is said only once all three reads are answered.
    if (states.includes('loading')) return <ActivityIndicator color={colors.primary} />;
    if (problem) return problem;
    return <EmptyState icon={ICON} title={t('family.grading.title')} body={t('family.grading.empty')} />;
  }

  return (
    <View style={{ gap: spacing[4] }}>
      {problem}
      {summaries.map((result) => (
        <PeriodResultCard key={`${result.classId}-${result.academicPeriodId}`} result={result} timeZone={timeZone} />
      ))}
      {subjectSections(results, lines).map((section) => (
        <View key={section.key || 'none'} style={{ gap: spacing[3] }}>
          <SectionLabel label={section.name ?? t('family.grading.noSubject')} />
          {section.lines.map((line) => (
            <PeriodGradeCard key={`${line.classId}-${line.academicPeriodId}`} line={line} />
          ))}
          {section.results.map((result) => (
            <ResultCard key={result.assessmentId} result={result} timeZone={timeZone} />
          ))}
        </View>
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.grading.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

/** The child's own result across subjects for a period. A rank and the size of the ranked group only when the API sent them. */
function PeriodResultCard({ result, timeZone }: { result: FamilyPeriodResult; timeZone: string | undefined }) {
  const t = useTranslations();
  const format = useFormatInstant(timeZone);
  const { colors } = useAppTheme();
  return (
    <Card style={{ borderWidth: 1.5, borderColor: colors.primary }}>
      <Text variant="caption">
        {[t('family.grading.overall.badge'), result.periodName, result.className].filter(Boolean).join(' · ')}
      </Text>
      {sent(result.averageScore) ? <Text variant="title">{t('family.grading.overall.average', { score: String(result.averageScore) })}</Text> : null}
      {result.gradeLabel ? <Text variant="heading">{result.gradeLabel}</Text> : null}
      {sent(result.totalScore) ? <Text>{t('family.grading.overall.total', { score: String(result.totalScore) })}</Text> : null}
      {sent(result.subjectsCounted) ? <Text>{t('family.grading.overall.subjects', { subjects: result.subjectsCounted })}</Text> : null}
      {rankLines(result).map((line) => (
        <Text key={line.key} variant="label">
          {t(line.key, line.values)}
        </Text>
      ))}
      {result.conductLabel ? <Text>{t('family.grading.overall.conduct', { conduct: result.conductLabel })}</Text> : null}
      {result.promotionDecision !== 'NONE' ? <Text variant="label">{t(PROMOTION_LABEL[result.promotionDecision])}</Text> : null}
      {result.homeroomComment ? <Text>{result.homeroomComment}</Text> : null}
      <Text variant="caption">{t('family.grading.overall.published', { when: format(result.publishedAt) })}</Text>
    </Card>
  );
}

function PeriodGradeCard({ line }: { line: FamilyPeriodGrade }) {
  const t = useTranslations();
  return (
    <Card>
      <Text variant="caption">
        {[t('family.grading.period.badge'), line.periodName ?? t('family.grading.period.unnamed'), line.className].filter(Boolean).join(' · ')}
      </Text>
      <Text variant="title">{sent(line.score) ? t('family.grading.period.score', { score: String(line.score) }) : t('family.grading.result.noMark')}</Text>
      {line.gradeLabel ? <Text variant="heading">{line.gradeLabel}</Text> : null}
      {line.teacherComment ? <Text>{line.teacherComment}</Text> : null}
    </Card>
  );
}

function ResultCard({ result, timeZone }: { result: FamilyResult; timeZone: string | undefined }) {
  const t = useTranslations();
  const { colors, spacing, radiusRoles } = useAppTheme();
  const format = useFormatInstant(timeZone);
  const formatDate = useFormatCivilDate();
  const kind = resultKind(result);
  return (
    <Card>
      <Text variant="caption">
        {[t(ASSESSMENT_TYPE_LABEL[result.assessmentType]), result.className, result.assessedOn ? formatDate(result.assessedOn) : null].filter(Boolean).join(' · ')}
      </Text>
      <Text variant="heading">{result.title}</Text>
      <Text variant="title">
        {kind === 'absent'
          ? t('family.grading.result.absent')
          : kind === 'excused'
            ? t('family.grading.result.excused')
            : kind === 'none'
              ? t('family.grading.result.noMark')
              : sent(result.maxScore)
                ? t('family.grading.result.score', { score: String(result.score), max: String(result.maxScore) })
                : String(result.score)}
      </Text>
      {result.gradeLabel ? <Text variant="heading">{result.gradeLabel}</Text> : null}
      {result.rubricScores.length > 0 ? (
        <View style={{ gap: spacing[2] }}>
          <Text variant="label">{t('family.grading.result.rubric')}</Text>
          {result.rubricScores.map((score, index) => (
            <View key={index}>
              <Text>{[score.criterionTitle, score.levelLabel, t('family.grading.result.points', { points: String(score.points) })].filter(Boolean).join(' · ')}</Text>
              {score.comment ? <Text variant="caption">{score.comment}</Text> : null}
            </View>
          ))}
        </View>
      ) : null}
      {result.feedback ? (
        <View style={{ gap: spacing[1], padding: spacing[3], borderRadius: radiusRoles.card, backgroundColor: colors.muted }}>
          <Text variant="label">{t('family.grading.result.feedback')}</Text>
          <Text>{result.feedback}</Text>
        </View>
      ) : null}
      <Text variant="caption">{t('family.grading.result.published', { when: format(result.publishedAt) })}</Text>
    </Card>
  );
}

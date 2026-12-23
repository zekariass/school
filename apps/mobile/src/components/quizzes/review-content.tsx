import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { describeAnswer, type Described } from '@/lib/quizzes/describe';
import type { Review, ReviewQuestion } from '@/lib/quizzes/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Card, Text } from '../ui';

/**
 * What the API released of the student's counted attempt, shown as it is: the answers, the verdicts, the points and the score
 * are the API's; nothing is compared, added up or guessed here.
 */
export function ReviewContent({ review, schoolId, forChild = false }: { review: Review; schoolId: string; forChild?: boolean }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const format = useFormatInstant(usePlaceOfSchool(schoolId)?.timeZone);
  return (
    <View style={{ gap: spacing[4] }}>
      <Text variant="title">{review.title}</Text>
      <Text variant="caption">{[t('family.quizzes.review.attempt', { number: review.attemptNumber }), review.submittedAt ? format(review.submittedAt) : null].filter(Boolean).join(' · ')}</Text>
      {review.score !== undefined && review.maxScore !== undefined ? (
        <Text variant="title2">{t('family.quizzes.review.score', { score: String(review.score), max: String(review.maxScore) })}</Text>
      ) : null}
      {review.questions.map((question, index) => (
        <ReviewItem key={question.id} question={question} number={index + 1} forChild={forChild} />
      ))}
    </View>
  );
}

function ReviewItem({ question, number, forChild }: { question: ReviewQuestion; number: number; forChild: boolean }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const released = question.correctAnswer;
  // The verdict is the API's: a green edge for a right answer, a red one for a wrong one, a plain card when none was released.
  const verdict = question.correct === true ? colors.success : question.correct === false ? colors.destructive : null;
  return (
    <Card style={verdict ? { borderColor: verdict, borderWidth: 1.5, borderStartWidth: 4 } : undefined}>
      <Text variant="caption">{t('family.quizzes.review.question', { number })}</Text>
      <Text variant="heading">{question.prompt}</Text>
      <Part title={t(forChild ? 'mobile.quizzes.guardian.answer' : 'family.quizzes.review.yourAnswer')}>
        <AnswerValue value={describeAnswer(question.type, question.options, question.targets, question.yourAnswer)} />
      </Part>
      {released ? (
        <Part title={t('family.quizzes.review.rightAnswer')}>
          <AnswerValue value={describeAnswer(question.type, question.options, question.targets, released)} />
          {released.tolerance ? <Text variant="caption">{t('family.quizzes.review.tolerance', { tolerance: String(released.tolerance) })}</Text> : null}
        </Part>
      ) : null}
      {question.explanation ? (
        <Part title={t('family.quizzes.review.explanation')}>
          <Text>{question.explanation}</Text>
        </Part>
      ) : null}
      {question.feedback ? (
        <Part title={t(forChild ? 'mobile.quizzes.guardian.feedback' : 'family.quizzes.review.feedback')}>
          <Text>{question.feedback}</Text>
        </Part>
      ) : null}
      {question.pointsAwarded !== undefined ? (
        <Text variant="label">{t('family.quizzes.review.points', { awarded: String(question.pointsAwarded), max: String(question.points) })}</Text>
      ) : null}
      {question.correct === true || question.correct === false ? (
        <Text variant="label" style={{ color: question.correct ? colors.success : colors.destructive }}>{t(question.correct ? 'family.quizzes.review.checkRight' : 'family.quizzes.review.checkWrong')}</Text>
      ) : null}
    </Card>
  );
}

function Part({ title, children }: { title: string; children: React.ReactNode }) {
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[1] }}>
      <Text variant="caption">{title}</Text>
      {children}
    </View>
  );
}

/** An answer in the words of its options, as plain text. */
function AnswerValue({ value }: { value: Described }) {
  const t = useTranslations();
  switch (value.kind) {
    case 'none':
      return <Text tone="muted">{t('family.quizzes.review.noAnswer')}</Text>;
    case 'bool':
      return <Text>{t(value.value ? 'family.quizzes.review.true' : 'family.quizzes.review.false')}</Text>;
    case 'text':
      return <Text>{value.text}</Text>;
    case 'list':
      return (
        <View>
          {value.items.map((item, index) => (
            <Text key={index}>{value.ordered ? `${index + 1}. ${item}` : `• ${item}`}</Text>
          ))}
        </View>
      );
    case 'pairs':
      return (
        <View>
          {value.pairs.map(([left, right], index) => (
            <Text key={index}>{`${left} → ${right}`}</Text>
          ))}
        </View>
      );
  }
}

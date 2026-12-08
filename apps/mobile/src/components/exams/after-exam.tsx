import { router } from 'expo-router';
import { useTranslations } from 'use-intl';

import { cardActions } from '@/lib/quizzes/model';
import { useQuizCards } from '@/lib/quizzes/queries';
import type { ExamCard } from '@/lib/exams/types';

import { Button } from '../ui';

/**
 * What follows an exam that is over: the results and the released answers are the quiz engine's (M18b), shown by the screens
 * that already exist, and only when the API's own quiz card says so (`resultsPublished`, `reviewAvailable`). An exam's quiz
 * appears in that list only once its marks are published. This component names no answer and asks no review itself. Only the
 * list's first page is read (low data): an older exam is found in the quizzes list.
 */
export function AfterExam({ schoolId, card }: { schoolId: string; card: Pick<ExamCard, 'quizId'> }) {
  const t = useTranslations();
  const { cards } = useQuizCards(schoolId);
  const quiz = cards.find((candidate) => candidate.quizId === card.quizId);
  if (!quiz) return null;
  const actions = cardActions(quiz);
  return (
    <>
      {actions.results ? <Button variant="ghost" label={t('family.quizzes.results')} onPress={() => router.push({ pathname: '/grading/results', params: { schoolId } })} /> : null}
      {actions.review ? (
        <Button
          variant="ghost"
          label={t('family.quizzes.seeAnswers')}
          onPress={() => router.push({ pathname: '/quizzes/review/[quizId]', params: { quizId: card.quizId, schoolId } })}
        />
      ) : null}
    </>
  );
}

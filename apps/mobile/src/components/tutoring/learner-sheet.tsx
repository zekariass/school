import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { useRef, useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { ApiRequestError } from '@/lib/api-error';
import { dateIn } from '@/lib/calendar/zone';
import { useDisplayZone } from '@/lib/country/place';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { localName } from '@/lib/tutor-directory/model';
import { useCurriculum } from '@/lib/tutor-directory/queries';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';
import { LEARNER_PROBLEM_LABEL } from '@/lib/tutoring/labels';
import { EMPTY_LEARNER, FIRST_NAME_MAX, createBody, draftOf, hasProblems, learnerProblems, monthNames, updateBody, type LearnerDraft, type LearnerProblems } from '@/lib/tutoring/learners';
import { learnersKey } from '@/lib/tutoring/keys';
import { createLearner, updateLearner } from '@/lib/tutoring/requests';
import type { Learner } from '@/lib/tutoring/types';

import { ProblemBanner } from '../problem-banner';
import { ChoiceField } from '../tutor-directory/choice-field';
import { Button, Sheet, Text, TextField } from '../ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Add a child, or edit one the adult added. Only a first name, the month and year of birth and (optionally) a grade: the form has
 * no field for anything else, and what is typed lives in this sheet's state only. A retry of the same unchanged form keeps its
 * `Idempotency-Key`; the API's refusal (the limit of ten, a bad grade) is shown in its own words and the form keeps what was typed.
 */
export function LearnerSheet({ learner, onClose }: { learner: Learner | null; onClose: () => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const zone = useDisplayZone();
  const curriculum = useCurriculum();
  const [draft, setDraft] = useState<LearnerDraft>(learner ? draftOf(learner) : EMPTY_LEARNER);
  const [tried, setTried] = useState(false);
  const attempt = useRef<Attempt | null>(null);
  const grades = [...(curriculum.data?.levels ?? [])]
    .sort((a, b) => (a.sequence ?? 0) - (b.sequence ?? 0))
    .flatMap((level) => (level.id ? [{ value: level.id, label: localName(level.name, locale) || level.code || level.id }] : []));

  const [now] = useState(() => Date.now());
  const today = dateIn(now, zone);
  const problems: LearnerProblems = tried ? learnerProblems(draft, { year: Number(today.slice(0, 4)), month: Number(today.slice(5, 7)) }) : {};
  const save = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (learner?.id) {
        const body = updateBody(draft, learner);
        return body ? updateLearner(learner.id, body) : learner;
      }
      const body = createBody(draft);
      attempt.current = attemptFor(attempt.current, body, randomUUID);
      return createLearner(body, attempt.current.key);
    },
    onSuccess: () => {
      attempt.current = null;
      void client.invalidateQueries({ queryKey: learnersKey });
      onClose();
    },
  });
  useAnnounce(save.error instanceof ApiRequestError ? save.error.problem?.detail : undefined);

  const set = (patch: Partial<LearnerDraft>) => {
    setDraft((current) => ({ ...current, ...patch }));
    save.reset();
  };

  function submit() {
    setTried(true);
    if (hasProblems(learnerProblems(draft, { year: Number(today.slice(0, 4)), month: Number(today.slice(5, 7)) }))) return;
    save.mutate();
  }

  return (
    <Sheet visible avoidKeyboard title={t(learner ? 'mobile.tutoring.children.form.editTitle' : 'mobile.tutoring.children.form.addTitle')} onClose={onClose}>
      <TextField
        label={t('mobile.tutoring.children.form.firstName')}
        hint={t('mobile.tutoring.children.form.firstNameHint')}
        error={problems.firstName ? t(LEARNER_PROBLEM_LABEL[problems.firstName]) : undefined}
        value={draft.firstName}
        onChangeText={(firstName) => set({ firstName })}
        maxLength={FIRST_NAME_MAX}
        autoCorrect={false}
        autoComplete="off"
        textContentType="none"
        importantForAutofill="no"
      />
      <View style={{ gap: spacing[1] }}>
        <ChoiceField label={t('mobile.tutoring.children.form.month')} noneLabel={t('mobile.tutoring.children.form.notChosen')} value={draft.birthMonth} options={monthNames(locale)} onChange={(birthMonth) => set({ birthMonth })} />
        {problems.birthMonth ? (
          <Text variant="caption" tone="destructive" accessibilityRole="alert">
            {t(LEARNER_PROBLEM_LABEL[problems.birthMonth])}
          </Text>
        ) : null}
      </View>
      <TextField
        label={t('mobile.tutoring.children.form.year')}
        error={problems.birthYear ? t(LEARNER_PROBLEM_LABEL[problems.birthYear]) : undefined}
        value={draft.birthYear}
        onChangeText={(birthYear) => set({ birthYear: birthYear.replace(/\D/g, '').slice(0, 4) })}
        keyboardType="number-pad"
        autoComplete="off"
        importantForAutofill="no"
      />
      {grades.length > 0 ? <ChoiceField label={t('mobile.tutoring.children.form.grade')} noneLabel={t('mobile.tutoring.children.form.gradeNone')} value={draft.gradeLevelId} options={grades} onChange={(gradeLevelId) => set({ gradeLevelId })} /> : null}
      <Text variant="caption">{t('mobile.tutoring.children.form.privacy')}</Text>
      {save.isError ? <ProblemBanner error={save.error} fallbackTitle={t('mobile.tutoring.children.form.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button label={t('common.save')} loading={save.isPending} onPress={submit} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}

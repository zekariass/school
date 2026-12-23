import { randomUUID } from 'expo-crypto';
import { Image } from 'expo-image';
import { usePreventRemove } from 'expo-router';
import { useReducer, useState } from 'react';
import { Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { changedByGroup, pinDraft, type DraftPin } from '@/lib/assignments/groups';
import { MAX_FILES, emptyHandIn, fileCount, handInFromDraft, handInProblems, handInReducer, isDirty, type HandInProblem, type HandInState } from '@/lib/assignments/handin';
import { LIMITS, acceptsPhotos, acceptsText, editableDraft, handInMode, phoneCanHandIn } from '@/lib/assignments/model';
import type { HandInEntry } from '@/lib/assignments/outbox';
import { handInOutbox, useHandInEntry } from '@/lib/assignments/runtime';
import type { Assignment, Submission } from '@/lib/assignments/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { FeedImage } from '../feed/feed-image';
import { Button, Card, SectionLabel, Text, TextField } from '../ui';

import { OutboxCard } from './outbox-card';
import { useHandInPhotos } from './use-handin-photos';

const PROBLEM_TEXT = {
  empty: 'mobile.assignments.handIn.needSomething',
  textTooLong: 'mobile.assignments.handIn.tooLong',
  tooManyFiles: 'mobile.assignments.handIn.tooManyFiles',
  textNotAccepted: 'mobile.assignments.handIn.textNotAccepted',
  photosNotAccepted: 'mobile.assignments.handIn.photosNotAccepted',
} as const satisfies Record<HandInProblem, string>;

/**
 * The hand-in of a child (their own, or a guardian's for a young child): words and pictures, then "Hand in". Taking a picture works
 * without a connection; pressing "Hand in" puts the work in the app's memory-only outbox, which uploads the pictures and hands the
 * work in as soon as there is a connection, with the same id every time, so nothing is made twice. What the form offers comes
 * from the API (`capabilities.canSubmit`, `acceptingSubmissions`, the attempt's own flags); the API still answers 409 for the rest
 * and its sentence is shown. Lateness is the school's clock, never the phone's.
 */
export function HandInSection({
  assignment,
  attempts,
  forStudentId,
  canStartAttempt,
  groupId,
  onRefresh,
}: {
  assignment: Assignment;
  attempts: readonly Submission[];
  /** Set when a guardian hands in for a child. */
  forStudentId?: string | undefined;
  canStartAttempt?: boolean | undefined;
  /** The student's group in group work. */
  groupId?: string | undefined;
  /** Asks the server for the group's latest version again. */
  onRefresh?: (() => void) | undefined;
}) {
  const t = useTranslations();
  const entry = useHandInEntry(assignment.id, forStudentId);
  const mode = handInMode(assignment, attempts, canStartAttempt);
  const draft = editableDraft(attempts);

  if (!entry && !mode) {
    if (assignment.capabilities.canSubmit && !phoneCanHandIn(assignment.submissionTypes)) {
      return (
        <Card>
          <Text>{t('mobile.assignments.handIn.needsPdf')}</Text>
        </Card>
      );
    }
    return null;
  }
  // The same form instance is kept until the work is sent; a failed hand-in that is changed comes back into it with its words and pictures.
  // In group work a teammate's draft must not remount the form and throw away what is being typed.
  return (
    <HandInForm
      key={assignment.groupWork ? 'group' : (draft?.id ?? 'new')}
      assignment={assignment}
      forStudentId={forStudentId}
      draft={mode === 'continue' ? draft : undefined}
      entry={entry}
      groupId={groupId}
      onRefresh={onRefresh}
    />
  );
}

function HandInForm({
  assignment,
  forStudentId,
  draft,
  entry,
  groupId,
  onRefresh,
}: {
  assignment: Assignment;
  forStudentId: string | undefined;
  draft: Submission | undefined;
  entry: HandInEntry | undefined;
  groupId: string | undefined;
  onRefresh: (() => void) | undefined;
}) {
  const t = useTranslations();
  const { colors, radii, spacing, radiusRoles } = useAppTheme();
  const [state, dispatch] = useReducer(handInReducer, undefined, () => (draft ? handInFromDraft(draft) : emptyHandIn()));
  const [opened, setOpened] = useState(state);
  const group = !!assignment.groupWork;
  // The version of the shared draft these words were started from (never a newer one that arrived meanwhile).
  const [base, setBase] = useState<DraftPin | null>(() => pinDraft(draft));
  const changed = group && changedByGroup(base, draft);
  const [pickerMessage, setPickerMessage] = useState<string | null>(null);
  const photos = useHandInPhotos({ dispatch });
  const types = assignment.submissionTypes;
  const problems = handInProblems(types, state);
  const blocking = problems.find((problem) => problem !== 'empty') ?? null;
  const [guard, setGuard] = useState(true);
  const dirty = isDirty(opened, state);

  usePreventRemove(dirty && guard && !entry, ({ repeat }) => {
    Alert.alert(t('mobile.assignments.handIn.discardTitle'), t('mobile.assignments.handIn.discardBody'), [
      { text: t('mobile.assignments.handIn.keepEditing'), style: 'cancel' },
      {
        text: t('mobile.assignments.handIn.discard'),
        style: 'destructive',
        onPress: () => {
          setGuard(false);
          repeat();
        },
      },
    ]);
  });

  function handIn() {
    if (problems.length > 0 || entry || changed) return;
    if (!group) return send();
    Alert.alert(t('mobile.assignments.team.confirmTitle'), t('mobile.assignments.team.confirmBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.assignments.handIn.submit'), onPress: send },
    ]);
  }

  function send() {
    // In group work only a draft that is still there is finished, with the version these words were started from.
    const open = group ? (draft ? base : null) : pinDraft(draft);
    handInOutbox.enqueue({
      clientOpId: randomUUID(),
      schoolId: assignment.schoolId,
      assignmentId: assignment.id,
      studentId: forStudentId,
      text: state.text,
      photos: state.photos,
      keptMediaIds: state.kept.map((file) => file.mediaId),
      draftSubmissionId: open?.id,
      ...(group ? { groupId, draftVersion: open?.version } : {}),
    });
    photos.handOff(state.photos);
    const cleared = emptyHandIn();
    dispatch({ type: 'reset', state: cleared });
    setOpened(cleared);
  }

  /** A hand-in the school refused: take it back to the form with its words and pictures, to change and try again. */
  function change(failed: HandInEntry) {
    const taken = handInOutbox.takeForEditing(failed.clientOpId);
    if (!taken) return;
    photos.adopt(taken.photos);
    const next: HandInState = {
      text: taken.text,
      photos: [...taken.photos],
      kept: (draft?.files ?? []).filter((file) => taken.keptMediaIds.includes(file.mediaId)),
    };
    dispatch({ type: 'reset', state: next });
    setOpened(next);
    // The words go back with the version they were written against, so a teammate's newer one is noticed.
    if (group) setBase(taken.patched ? pinDraft(draft) : taken.draftSubmissionId ? { id: taken.draftSubmissionId, version: taken.draftVersion ?? 0 } : null);
    onRefresh?.();
  }

  /** Takes the group's latest version: their words replace the screen's, or the screen's will replace theirs. */
  function takeLatest(keepMine: boolean) {
    if (!keepMine) {
      const next = draft ? handInFromDraft(draft) : emptyHandIn();
      for (const photo of state.photos) photos.remove(photo.key);
      dispatch({ type: 'reset', state: next });
      setOpened(next);
    }
    setBase(pinDraft(draft));
  }

  if (entry) return <OutboxCard entry={entry} onEdit={change} />;

  const photosOk = acceptsPhotos(types);
  const textOk = acceptsText(types);
  const count = fileCount(state);

  return (
    <View style={{ gap: spacing[3] }}>
      <SectionLabel label={group ? t('mobile.assignments.team.handInTitle') : draft ? t('mobile.assignments.handIn.finishTitle') : t('mobile.assignments.handIn.title')} />
      <Text variant="caption">{t('mobile.assignments.handIn.offlineHint')}</Text>
      {changed ? (
        <Card accessibilityLiveRegion="polite">
          <Text>{t('mobile.assignments.team.changedNotice')}</Text>
          <Button variant="ghost" label={t('mobile.assignments.team.takeTheirs')} onPress={() => takeLatest(false)} />
          <Button variant="ghost" label={t('mobile.assignments.team.keepMine')} onPress={() => takeLatest(true)} />
        </Card>
      ) : null}

      {textOk ? (
        <TextField
          label={t('mobile.assignments.handIn.textLabel')}
          value={state.text}
          onChangeText={(value) => dispatch({ type: 'text', value })}
          multiline
          placeholder={t('mobile.assignments.handIn.textPlaceholder')}
          hint={t('mobile.assignments.handIn.counter', { used: [...state.text].length, max: LIMITS.text })}
          error={problems.includes('textTooLong') ? t('mobile.assignments.handIn.tooLong', { max: LIMITS.text }) : undefined}
          style={{ minHeight: 140, textAlignVertical: 'top' }}
        />
      ) : null}

      {photosOk ? (
        <View style={{ gap: spacing[3] }}>
          <Text variant="label">{t('mobile.assignments.handIn.photos')}</Text>
          <Text variant="caption">{t('mobile.assignments.handIn.photosHint', { max: MAX_FILES })}</Text>
          {state.kept.map((file) => (
            <View key={file.mediaId} style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
              <FeedImage mediaId={file.mediaId} available={file.variants} variant="THUMB" label={t('mobile.assignments.handIn.keptPhoto')} style={{ width: 72, height: 72, borderRadius: radii.lg }} />
              <View style={{ flex: 1 }}>
                <Text variant="caption">{t('mobile.assignments.handIn.keptPhoto')}</Text>
              </View>
              <Button variant="destructive" fullWidth={false} label={t('mobile.assignments.handIn.remove')} onPress={() => dispatch({ type: 'removeKept', mediaId: file.mediaId })} />
            </View>
          ))}
          {state.photos.map((photo, index) => (
            <View key={photo.key} style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
              <Image
                source={{ uri: photo.uri }}
                cachePolicy="none"
                contentFit="cover"
                accessibilityLabel={t('mobile.assignments.file.label', { n: state.kept.length + index + 1, total: count })}
                style={{ width: 72, height: 72, borderRadius: radii.lg, backgroundColor: colors.muted }}
              />
              <View style={{ flex: 1 }}>
                <Text variant="caption">{t('mobile.assignments.handIn.onPhone')}</Text>
              </View>
              <Button variant="destructive" fullWidth={false} label={t('mobile.assignments.handIn.remove')} onPress={() => photos.remove(photo.key)} />
            </View>
          ))}
          {count < MAX_FILES ? (
            <View style={{ flexDirection: 'row', gap: spacing[2] }}>
              <View style={{ flex: 1 }}>
                <Button variant="ghost" label={t('media.picker.takePhoto')} onPress={() => void photos.add('camera').then(setPickerMessage)} />
              </View>
              <View style={{ flex: 1 }}>
                <Button variant="ghost" label={t('media.picker.chooseFromLibrary')} onPress={() => void photos.add('library').then(setPickerMessage)} />
              </View>
            </View>
          ) : null}
          {pickerMessage ? (
            <Text variant="caption" tone="destructive" accessibilityLiveRegion="polite">
              {pickerMessage}
            </Text>
          ) : null}
        </View>
      ) : null}

      {blocking ? (
        <Text variant="caption" tone="destructive" accessibilityLiveRegion="polite">
          {t(PROBLEM_TEXT[blocking], { max: blocking === 'tooManyFiles' ? MAX_FILES : LIMITS.text })}
        </Text>
      ) : problems.includes('empty') ? (
        <Text variant="caption">{t(PROBLEM_TEXT.empty)}</Text>
      ) : null}

      <Button label={t('mobile.assignments.handIn.submit')} disabled={problems.length > 0 || changed} onPress={handIn} />
    </View>
  );
}

import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { useReducer, useRef, useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { usePhotoUploads } from '@/components/media/use-photo-uploads';
import { useAnnounce } from '@/lib/a11y/use-announce';
import { currencyDigits, currencyUnits, formatMoney } from '@/lib/fees/money';
import { ApiRequestError } from '@/lib/api-error';
import { gk } from '@/lib/groups/keys';
import { holdAttemptAfter } from '@/lib/lessons/hold';
import { createClass, updateClass } from '@/lib/groups/requests';
import { useMe } from '@/lib/auth/use-me';
import { CLASS_LIMITS, EMPTY_CLASS, classImageTarget, classProblems, draftOfClass, returnsToReview, toClassCreate, toClassUpdate, type ClassDraft, type ClassProblem } from '@/lib/groups/rules';
import { CHILD_AGE_GROUPS, type ClassMine } from '@/lib/groups/types';
import { defaultHomeArea, homeAreaOptions } from '@/lib/groups/places';
import { reduceAttachments, readyAttachments, type Attachment } from '@/lib/media/attachments';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { AGE_LABEL } from '@/lib/tutor-directory/labels';
import { localName } from '@/lib/tutor-directory/model';
import { useCountries } from '@/lib/tutor-directory/queries';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';
import { MEDIA_LABEL } from '@/lib/tutoring/labels';
import { useOwnProfile, useOwnServices } from '@/lib/tutoring/queries';
import { priceProblemOf } from '@/lib/tutoring/service-form';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { ChoiceField } from '../tutor-directory/choice-field';
import { ChipSelect } from '../tutoring/chips';
import { Button, Sheet, Text, TextField } from '../ui';

import { ClassImageField } from './class-image-field';

const PROBLEM_LABEL = {
  titleShort: 'mobile.groups.tutor.problem.titleShort',
  titleLong: 'mobile.groups.tutor.problem.titleLong',
  descriptionRequired: 'mobile.groups.tutor.problem.descriptionRequired',
  descriptionLong: 'mobile.groups.tutor.problem.descriptionLong',
  subjectRequired: 'mobile.groups.tutor.problem.subjectRequired',
  ageGroupsRequired: 'mobile.groups.tutor.problem.ageGroupsRequired',
  priceInvalid: 'mobile.groups.tutor.problem.priceInvalid',
  areaRequired: 'mobile.groups.home.tutor.problem.areaRequired',
  minutesRequired: 'mobile.groups.tutor.problem.minutesRequired',
  learnersInvalid: 'mobile.groups.tutor.problem.learnersInvalid',
  learnersOrder: 'mobile.groups.tutor.problem.learnersOrder',
} as const satisfies Record<ClassProblem, string>;

const imageReducer = (list: Attachment[], action: Parameters<typeof reduceAttachments>[1]) => reduceAttachments(list, action, 1);

/**
 * Create a group class or change one (a phone-sized form; longer words are easier on the website, and it says so). **A class is for
 * adults OR for children, never both** (D64): the body is exactly `["ADULT"]` or children's groups only, and a form with neither is
 * refused here and by the API. The price is per learner per class, in the tutor's currency; the API's price-floor refusal (422
 * `tutoring.price_below_floor`) is shown beside the price with the floor. The title, description and picture are reviewed with the
 * listing: a change of them says so first. The picture must show nobody but the tutor. What is typed lives in this sheet's state only;
 * a retry of the same unchanged new class keeps its `Idempotency-Key`.
 */
export function ClassSheet({ mine, onClose }: { mine: ClassMine | null; onClose: () => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const profile = useOwnProfile();
  const services = useOwnServices();
  const countries = useCountries();
  const currency = services.data?.currencyCode;
  const digits = currency ? currencyDigits(currency, currencyUnits(countries.data)) : 2;
  const durations = services.data?.durations;
  const subjects = (profile.data?.subjects ?? []).flatMap((subject) => (subject.id ? [{ value: subject.id, label: subject.subjectName ?? '' }] : []));
  // M47d: a class at a place (no money through the platform) needs home tutorials on and an area one of the tutor's home services covers.
  const homeOn = services.data?.homeEnabled === true;
  const areas = homeAreaOptions(services.data?.services, (names) => localName(names, locale));
  const [draft, setDraft] = useState<ClassDraft>(() => (mine ? draftOfClass(mine, currency, digits) : EMPTY_CLASS));
  const home = draft.delivery === 'HOME';
  // The only area there is is chosen for a new class (the tutor picks among several).
  const areaId = draft.areaId || (!mine ? defaultHomeArea(areas) : '');
  const [tried, setTried] = useState(false);
  const [attachments, dispatch] = useReducer(imageReducer, []);
  // The picture belongs to the tutor: purpose GROUP_CLASS in their own USER context (the API refuses an upload without it).
  const me = useMe();
  const imageTarget = classImageTarget(me.data?.id);
  const photos = usePhotoUploads({ dispatch, target: imageTarget ?? { purpose: 'GROUP_CLASS', context: { type: 'USER', id: '' } } });
  const attempt = useRef<Attempt | null>(null);
  // The upload that became READY is the class's picture (derived, not copied into the draft by an effect).
  const ready = readyAttachments(attachments)[0]?.mediaId;
  const form: ClassDraft = { ...draft, areaId, ...(ready ? { imageMediaId: ready } : {}) };
  const problems = classProblems(form, currency ? digits : undefined, durations);
  const update = mine ? toClassUpdate(form, mine, digits) : null;
  const money = (minor: number) => (currency ? formatMoney(minor, currency, locale, { [currency]: digits }) : String(minor));

  const save = useMutation({
    gcTime: 0,
    // A class is only saved with a connection: offline it fails at once, nothing waits to be replayed.
    networkMode: 'always',
    mutationFn: async () => {
      if (mine?.id) return update ? updateClass(mine.id, update) : mine;
      const body = toClassCreate(form, digits);
      const current = attemptFor(attempt.current, body, randomUUID);
      attempt.current = current;
      try {
        return await createClass(body, current.key);
      } catch (error) {
        // The key stays only while it is not known whether the class was made (no answer, a 5xx); a refusal the server gave renews it.
        attempt.current = holdAttemptAfter(current, { ok: false, status: error instanceof ApiRequestError ? error.status : undefined, code: error instanceof ApiRequestError ? error.problem?.code : undefined });
        throw error;
      }
    },
    onSuccess: () => {
      attempt.current = null;
      if (form.imageMediaId) photos.adopt([form.imageMediaId]);
      void client.invalidateQueries({ queryKey: gk.mine });
      onClose();
    },
  });
  const floor = priceProblemOf(save.error);
  useAnnounce(floor ? t('mobile.groups.tutor.form.floorRefused') : undefined);

  const set = (patch: Partial<ClassDraft>) => {
    setDraft((current) => ({ ...current, ...patch }));
    save.reset();
  };
  const busyUpload = attachments.some((item) => item.status === 'preparing' || item.status === 'uploading');
  const show = (key: ClassProblem) => (tried && problems.includes(key) ? t(PROBLEM_LABEL[key]) : undefined);

  function submit() {
    setTried(true);
    if (problems.length > 0 || busyUpload) return;
    save.mutate();
  }

  return (
    <Sheet visible avoidKeyboard title={t(mine ? 'mobile.groups.tutor.form.editTitle' : 'mobile.groups.tutor.form.addTitle')} onClose={onClose}>
      <Text variant="caption">{t('mobile.groups.tutor.form.hint')}</Text>
      <TextField
        label={t('mobile.groups.tutor.form.title')}
        hint={t('mobile.groups.tutor.form.titleHint', { min: CLASS_LIMITS.titleMin, max: CLASS_LIMITS.titleMax })}
        error={show('titleShort') ?? show('titleLong')}
        value={draft.title}
        onChangeText={(title) => set({ title })}
        maxLength={CLASS_LIMITS.titleMax}
        autoComplete="off"
      />
      <TextField
        label={t('mobile.groups.tutor.form.description')}
        hint={t('mobile.groups.tutor.form.descriptionHint', { max: CLASS_LIMITS.descriptionMax })}
        error={show('descriptionRequired') ?? show('descriptionLong')}
        value={draft.description}
        onChangeText={(description) => set({ description })}
        multiline
        maxLength={CLASS_LIMITS.descriptionMax}
        style={{ minHeight: 110, textAlignVertical: 'top', paddingTop: 12 }}
      />
      <Text variant="caption">{t('mobile.groups.tutor.form.webHint')}</Text>

      {subjects.length === 0 ? (
        <Text variant="caption">{t('mobile.groups.tutor.form.noSubjects')}</Text>
      ) : (
        <ChoiceField label={t('mobile.groups.tutor.form.subject')} noneLabel={t('mobile.groups.tutor.form.chooseSubject')} value={draft.subjectId} options={subjects} onChange={(subjectId) => set({ subjectId })} />
      )}
      {show('subjectRequired') ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert">
          {show('subjectRequired')}
        </Text>
      ) : null}

      {/* Where the class is taught is fixed once the class exists (the API refuses a change). */}
      {!mine && homeOn ? (
        <View style={{ gap: spacing[2] }}>
          <Text variant="label">{t('mobile.groups.home.tutor.where')}</Text>
          <ChipSelect
            accessibilityLabel={t('mobile.groups.home.tutor.where')}
            options={[
              { value: 'ONLINE', label: t('mobile.groups.home.tutor.whereOnline') },
              { value: 'HOME', label: t('mobile.groups.home.tutor.wherePlace') },
            ]}
            selected={[draft.delivery]}
            onChange={([delivery]) => delivery && set({ delivery })}
          />
          <Text variant="caption">{t('mobile.groups.home.tutor.whereHint')}</Text>
        </View>
      ) : null}

      {home ? (
        <View style={{ gap: spacing[2] }}>
          {areas.length === 0 ? (
            <Text variant="caption">{t('mobile.groups.home.tutor.noAreas')}</Text>
          ) : (
            <ChoiceField label={t('mobile.groups.home.tutor.area')} noneLabel={t('mobile.groups.home.tutor.chooseArea')} value={areaId} options={areas} onChange={(next) => set({ areaId: next })} />
          )}
          <Text variant="caption">{t('mobile.groups.home.tutor.areaHint')}</Text>
          {show('areaRequired') ? (
            <Text variant="caption" tone="destructive" accessibilityRole="alert">
              {show('areaRequired')}
            </Text>
          ) : null}
        </View>
      ) : (
        <View style={{ gap: spacing[2] }}>
          <Text variant="label">{t('mobile.groups.tutor.form.media')}</Text>
          <ChipSelect
            accessibilityLabel={t('mobile.groups.tutor.form.media')}
            options={(['VIDEO', 'AUDIO'] as const).map((format) => ({ value: format, label: t(MEDIA_LABEL[format]) }))}
            selected={[draft.mediaFormat]}
            onChange={([format]) => format && set({ mediaFormat: format })}
          />
        </View>
      )}

      <View style={{ gap: spacing[2] }}>
        <Text variant="label">{t('mobile.groups.tutor.form.audience')}</Text>
        <ChipSelect
          accessibilityLabel={t('mobile.groups.tutor.form.audience')}
          options={[
            { value: 'CHILDREN', label: t('mobile.groups.tutor.form.audienceChildren') },
            { value: 'ADULTS', label: t('mobile.groups.tutor.form.audienceAdults') },
          ]}
          selected={[draft.audience]}
          onChange={([audience]) => audience && set({ audience })}
        />
        {draft.audience === 'CHILDREN' ? (
          <>
            <Text variant="label">{t('mobile.groups.tutor.form.childGroups')}</Text>
            <ChipSelect
              multiple
              accessibilityLabel={t('mobile.groups.tutor.form.childGroups')}
              options={CHILD_AGE_GROUPS.map((group) => ({ value: group, label: t(AGE_LABEL[group]) }))}
              selected={draft.childGroups}
              onChange={(childGroups) => set({ childGroups })}
            />
          </>
        ) : null}
        <Text variant="caption">{t('mobile.groups.tutor.form.audienceHint')}</Text>
        {show('ageGroupsRequired') ? (
          <Text variant="caption" tone="destructive" accessibilityRole="alert">
            {show('ageGroupsRequired')}
          </Text>
        ) : null}
      </View>

      <TextField
        label={home ? t('mobile.groups.home.tutor.priceOptional', { currency: currency ?? '' }) : currency ? t('mobile.groups.tutor.form.price', { currency }) : t('mobile.groups.tutor.form.priceNoCurrency')}
        hint={home ? t('mobile.groups.home.tutor.priceHint') : t('mobile.groups.tutor.form.priceHint')}
        error={floor?.code === 'tutoring.price_below_floor' ? (floor.floorMinor !== undefined ? t('mobile.groups.tutor.form.floor', { amount: money(floor.floorMinor) }) : t('mobile.groups.tutor.form.floorRefused')) : show('priceInvalid')}
        value={draft.price}
        onChangeText={(price) => set({ price })}
        keyboardType="decimal-pad"
        autoComplete="off"
      />

      <View style={{ gap: spacing[2] }}>
        <Text variant="label">{t('mobile.groups.tutor.form.minutes')}</Text>
        <ChipSelect
          accessibilityLabel={t('mobile.groups.tutor.form.minutes')}
          options={(durations ?? []).map((minutes) => ({ value: String(minutes), label: t('mobile.groups.card.minutes', { minutes }) }))}
          selected={draft.minutes ? [draft.minutes] : []}
          onChange={([minutes]) => minutes && set({ minutes })}
        />
        {show('minutesRequired') ? (
          <Text variant="caption" tone="destructive" accessibilityRole="alert">
            {show('minutesRequired')}
          </Text>
        ) : null}
      </View>

      <View style={{ flexDirection: 'row', gap: spacing[3] }}>
        <View style={{ flex: 1 }}>
          <TextField label={t('mobile.groups.tutor.form.minLearners')} value={draft.minLearners} onChangeText={(minLearners) => set({ minLearners })} keyboardType="number-pad" error={show('learnersInvalid') ?? show('learnersOrder')} />
        </View>
        <View style={{ flex: 1 }}>
          <TextField label={t('mobile.groups.tutor.form.maxLearners')} hint={t('mobile.groups.tutor.form.learnersMax', { max: CLASS_LIMITS.learnersMax })} value={draft.maxLearners} onChangeText={(maxLearners) => set({ maxLearners })} keyboardType="number-pad" />
        </View>
      </View>

      <ClassImageField canAdd={imageTarget !== null} value={form.imageMediaId} attachments={attachments} photos={photos} onChange={(imageMediaId) => set({ imageMediaId })} />

      {mine && returnsToReview(update) ? (
        <Text variant="caption" accessibilityRole="alert">
          {t('mobile.groups.tutor.form.reviewWarning')}
        </Text>
      ) : null}
      {save.isError && !floor ? <ProblemBanner error={save.error} fallbackTitle={t('mobile.groups.tutor.form.saveFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button label={t(mine ? 'mobile.groups.tutor.form.saveChanges' : 'mobile.groups.tutor.form.add')} loading={save.isPending} disabled={busyUpload} onPress={submit} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}

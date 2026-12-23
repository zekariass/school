import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { EVIDENCE_SOURCE_LABEL, MASTERY_LEVELS, LEVEL_LABEL, hasBasisNote, isEvidenceSource, levelCounts, objectiveLine, pickText, scorePercent } from '@/lib/curriculum/model';
import { useEvidence, useMastery } from '@/lib/curriculum/queries';
import { viewState } from '@/lib/curriculum/state';
import type { Evidence, Mastery } from '@/lib/curriculum/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Card, EmptyState, Notice, SegmentedControl, Tag, TagRow, Text } from '../ui';

import { LevelMeter } from './level-meter';
import { NeedsConnection } from './needs-connection';
import { RecordSheet } from './record-sheet';

const ICON = { ios: 'chart.bar.fill', android: 'bar_chart' } as const;

type Tab = 'levels' | 'evidence';

/** The tone of a level's count tag (the words carry the meaning). */
const LEVEL_TONE: Record<(typeof MASTERY_LEVELS)[number], 'neutral' | 'primary' | 'success'> = {
  NOT_STARTED: 'neutral',
  EMERGING: 'primary',
  DEVELOPING: 'primary',
  PROFICIENT: 'success',
  MASTERED: 'success',
};

/**
 * One student's levels and evidence, exactly as the API answers them for this reader: the student, their teachers and their
 * guardians (everybody else gets a 404, shown as "nothing to show", never "not allowed"). The teacher's note appears only when
 * the API sent it (staff). Evidence is not mastery: it is listed apart and read only once its tab is opened (the API audits
 * every read of somebody else's progress). Nothing is stored, put in a route, a title or a log; the cache forgets it after
 * three minutes.
 */
export function StudentProgress({
  schoolId,
  studentId,
  studentName,
  canRecord = false,
}: {
  schoolId: string;
  studentId: string;
  /** For the record sheet's title only. */
  studentName?: string | undefined;
  /** Offered to teachers who may record; the API decides again (one sentence for every refusal). */
  canRecord?: boolean;
}) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [tab, setTab] = useState<Tab>('levels');
  const [evidenceOpened, setEvidenceOpened] = useState(false);
  const [recording, setRecording] = useState(false);
  const [saved, setSaved] = useState(false);

  function choose(next: Tab) {
    if (next === 'evidence') setEvidenceOpened(true);
    setTab(next);
  }

  return (
    <View style={{ gap: spacing[4] }}>
      <Notice tone="info">{t('mobile.curriculum.help')}</Notice>
      {canRecord ? (
        <Button
          label={t('mobile.curriculum.record.open')}
          onPress={() => {
            setSaved(false);
            setRecording(true);
          }}
        />
      ) : null}
      {saved ? (
        <Notice tone="success" accessibilityRole="alert" accessibilityLiveRegion="polite">
          {t('mobile.curriculum.record.saved')}
        </Notice>
      ) : null}
      <SegmentedControl<Tab>
        accessibilityLabel={t('mobile.curriculum.tabs.label')}
        value={tab}
        onChange={choose}
        options={[
          { value: 'levels', label: t('mobile.curriculum.tabs.levels') },
          { value: 'evidence', label: t('mobile.curriculum.tabs.evidence') },
        ]}
      />
      {tab === 'levels' ? <LevelsList schoolId={schoolId} studentId={studentId} /> : <EvidenceList schoolId={schoolId} studentId={studentId} enabled={evidenceOpened} />}
      {recording ? (
        <RecordSheet
          schoolId={schoolId}
          studentId={studentId}
          studentName={studentName}
          onClose={() => setRecording(false)}
          onSaved={() => {
            setSaved(true);
            setTab('levels');
          }}
        />
      ) : null}
    </View>
  );
}

/** What an unreadable answer says here, shared by both lists. */
function Unreadable({ state, error, onRetry }: { state: 'offline' | 'off' | 'gone' | 'error'; error: unknown; onRetry: () => void }) {
  const t = useTranslations();
  if (state === 'offline') return <NeedsConnection onRetry={onRetry} />;
  if (state === 'off') return <EmptyState icon={ICON} title={t('mobile.curriculum.title')} body={t('mobile.curriculum.off')} />;
  if (state === 'gone') return <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.curriculum.gone.title')} body={t('mobile.curriculum.gone.body')} />;
  return <ProblemBanner error={error} fallbackTitle={t('mobile.curriculum.loadFailed')} fallbackBody={t('mobile.curriculum.tryAgain')} onRetry={onRetry} />;
}

function LevelsList({ schoolId, studentId }: { schoolId: string; studentId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { query, items } = useMastery(schoolId, studentId);
  const timeZone = usePlaceOfSchool(schoolId)?.timeZone;
  const state = viewState(query, items.length > 0);
  const retry = () => void query.refetch();

  if (state === 'loading') return <ActivityIndicator color={colors.primary} />;
  if (state === 'offline' || state === 'off' || state === 'gone' || state === 'error') return <Unreadable state={state} error={query.error} onRetry={retry} />;
  if (state === 'empty') return <EmptyState icon={ICON} title={t('mobile.curriculum.title')} body={t('mobile.curriculum.levelsEmpty')} />;

  const counts = levelCounts(items);
  return (
    <View style={{ gap: spacing[3] }}>
      <TagRow>
        {MASTERY_LEVELS.map((level) => (
          <Tag key={level} label={`${t(LEVEL_LABEL[level])} ${counts[level]}`} tone={LEVEL_TONE[level]} />
        ))}
      </TagRow>
      <Text variant="caption">{t('mobile.curriculum.summaryNote')}</Text>
      {items.map((item) => (
        <LevelCard key={item.id} item={item} timeZone={timeZone} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.curriculum.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

function LevelCard({ item, timeZone }: { item: Mastery; timeZone: string | undefined }) {
  const t = useTranslations();
  const { colors, spacing, radiusRoles } = useAppTheme();
  const { locale } = usePreferences();
  const format = useFormatInstant(timeZone);
  const { code, text } = objectiveLine(item.objective, locale);
  const topic = pickText(item.objective.topicTitle, locale);
  return (
    <Card>
      {code ? <Text variant="caption">{code}</Text> : null}
      <Text variant="heading">{text}</Text>
      {topic ? <Text variant="caption">{topic}</Text> : null}
      <LevelMeter level={item.level} />
      <Text variant="caption">{t('mobile.curriculum.decidedOn', { when: format(item.decidedAt) })}</Text>
      {hasBasisNote(item) ? (
        <View style={{ gap: spacing[1], padding: spacing[3], borderRadius: radiusRoles.card, backgroundColor: colors.muted }}>
          <Text variant="label">{t('mobile.curriculum.teacherNote')}</Text>
          <Text>{item.basisNote}</Text>
        </View>
      ) : null}
    </Card>
  );
}

function EvidenceList({ schoolId, studentId, enabled }: { schoolId: string; studentId: string; enabled: boolean }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { query, items } = useEvidence(schoolId, studentId, enabled);
  const timeZone = usePlaceOfSchool(schoolId)?.timeZone;
  const state = viewState(query, items.length > 0);
  const retry = () => void query.refetch();

  if (!enabled || state === 'loading') return <ActivityIndicator color={colors.primary} />;
  if (state === 'offline' || state === 'off' || state === 'gone' || state === 'error') return <Unreadable state={state} error={query.error} onRetry={retry} />;
  if (state === 'empty') return <EmptyState icon={ICON} title={t('mobile.curriculum.title')} body={t('mobile.curriculum.evidenceEmpty')} />;

  return (
    <View style={{ gap: spacing[3] }}>
      <Text variant="caption">{t('mobile.curriculum.evidenceHelp')}</Text>
      {items.map((item) => (
        <EvidenceCard key={item.id} item={item} timeZone={timeZone} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.curriculum.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

function EvidenceCard({ item, timeZone }: { item: Evidence; timeZone: string | undefined }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const format = useFormatInstant(timeZone);
  const { code, text } = objectiveLine(item.objective, locale);
  const topic = pickText(item.objective.topicTitle, locale);
  const percent = scorePercent(item.scoreNormalized);
  return (
    <Card>
      <Text variant="caption">
        {[isEvidenceSource(item.source) ? t(EVIDENCE_SOURCE_LABEL[item.source]) : item.source, code].filter(Boolean).join(' · ')}
      </Text>
      <Text variant="heading">{text}</Text>
      {topic ? <Text variant="caption">{topic}</Text> : null}
      <Text variant="caption">{[format(item.observedAt), percent !== null ? t('mobile.curriculum.score', { percent }) : null].filter(Boolean).join(' · ')}</Text>
    </Card>
  );
}

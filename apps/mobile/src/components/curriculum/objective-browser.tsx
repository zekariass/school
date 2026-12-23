import { useState } from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import {
  BROWSE_START,
  type BrowseState,
  browseStep,
  canStepBack,
  crumbs,
  currentTopic,
  listsObjectives,
  openTopic,
  parentTopicId,
  pickLevel,
  pickSubject,
  pickVersion,
  soleVersion,
  stepBack,
  topicHint,
  usableVersions,
} from '@/lib/curriculum/browse';
import { objectiveLine, pickText } from '@/lib/curriculum/model';
import { useBrowseLevels, useBrowseObjectives, useBrowseSubjects, useBrowseTopics, useBrowseVersions } from '@/lib/curriculum/queries';
import type { BrowseTopic, Objective } from '@/lib/curriculum/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Text } from '../ui';

const HINT = {
  both: 'mobile.curriculum.browse.opensBoth',
  topics: 'mobile.curriculum.browse.opensTopics',
  objectives: 'mobile.curriculum.browse.opensObjectives',
} as const;

/**
 * Browse the school's curriculum down to one objective: subject, then grade, then the topics of that subject and grade (as deep as
 * the curriculum goes) and the objectives of a topic. The curriculum version is chosen for the person when the school follows
 * only one in force today. Every list is asked of the API when it is opened, paged, and shown exactly as sent (the API's order,
 * nothing filtered). The state lives in the component only: it is not a route, nothing is stored, and the choice is handed to the
 * parent, which owns it.
 */
export function ObjectiveBrowser({ schoolId, onPick }: { schoolId: string; onPick: (objective: Objective) => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { locale } = usePreferences();
  const [state, setState] = useState<BrowseState>(BROWSE_START);

  const versions = useBrowseVersions(schoolId, true);
  const sole = versions.data ? soleVersion(versions.data) : null;
  // A sole version is chosen for the person (and cannot be left).
  const view: BrowseState = !state.versionId && sole ? { ...state, versionId: sole.id } : state;
  const step = browseStep(view);

  const subjects = useBrowseSubjects(schoolId, view.versionId);
  const levels = useBrowseLevels(schoolId, view.versionId, !!view.subjectId);

  const trail = crumbs(view, { versions: versions.data, subjects: subjects.data, levels: levels.data }, locale, { showVersion: sole === null });
  const back = canStepBack(view, sole !== null);

  return (
    <View style={{ gap: spacing[3] }}>
      {back ? <Button variant="ghost" fullWidth={false} label={t('mobile.curriculum.browse.back')} onPress={() => setState(stepBack(view))} /> : null}
      {trail.length > 0 ? <Text variant="caption">{t('mobile.curriculum.browse.trail', { path: trail.join(' › ') })}</Text> : null}

      {step === 'version' ? (
        versions.isPending ? (
          <ActivityIndicator />
        ) : versions.isError ? (
          <Failed error={versions.error} onRetry={() => void versions.refetch()} />
        ) : usableVersions(versions.data).length === 0 ? (
          <Empty text={t('mobile.curriculum.browse.noVersions')} />
        ) : (
          <Choices title={t('mobile.curriculum.browse.version')}>
            {usableVersions(versions.data).map((version) => (
              <Row
                key={version.id}
                label={t('mobile.curriculum.browse.versionRow', { name: version.name, label: version.versionLabel })}
                onPress={() => setState(pickVersion(version.id))}
              />
            ))}
          </Choices>
        )
      ) : null}

      {step === 'subject' ? (
        subjects.isPending ? (
          <ActivityIndicator />
        ) : subjects.isError ? (
          <Failed error={subjects.error} onRetry={() => void subjects.refetch()} />
        ) : subjects.data.length === 0 ? (
          <Empty text={t('mobile.curriculum.browse.noSubjects')} />
        ) : (
          <Choices title={t('mobile.curriculum.browse.subject')}>
            {subjects.data.map((subject) => (
              <Row key={subject.id} label={pickText(subject.name, locale)} onPress={() => setState(pickSubject(view, subject.id))} />
            ))}
          </Choices>
        )
      ) : null}

      {step === 'level' ? (
        levels.isPending ? (
          <ActivityIndicator />
        ) : levels.isError ? (
          <Failed error={levels.error} onRetry={() => void levels.refetch()} />
        ) : levels.data.length === 0 ? (
          <Empty text={t('mobile.curriculum.browse.noLevels')} />
        ) : (
          <Choices title={t('mobile.curriculum.browse.level')}>
            {levels.data.map((level) => (
              <Row key={level.id} label={pickText(level.name, locale)} onPress={() => setState(pickLevel(view, level.id))} />
            ))}
          </Choices>
        )
      ) : null}

      {step === 'topics' ? <TopicsStep schoolId={schoolId} state={view} onOpen={(topic) => setState(openTopic(view, topic))} onPick={onPick} /> : null}
    </View>
  );
}

/** The topics under the current place (a grade, or an opened topic) and, for an opened topic, its own objectives. */
function TopicsStep({ schoolId, state, onOpen, onPick }: { schoolId: string; state: BrowseState; onOpen: (topic: BrowseTopic) => void; onPick: (objective: Objective) => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { locale } = usePreferences();
  const topic = currentTopic(state);
  // An opened topic without sub-topics has nothing to ask for.
  const wantsTopics = topic === null || topic.hasChildren;
  const topics = useBrowseTopics(schoolId, {
    versionId: state.versionId,
    subjectId: state.subjectId,
    levelId: state.levelId,
    parentTopicId: parentTopicId(state) ?? null,
    enabled: wantsTopics,
  });
  const wantsObjectives = listsObjectives(topic);
  const objectives = useBrowseObjectives(schoolId, state.versionId, wantsObjectives ? topic!.id : null);

  const topicsEmpty = !wantsTopics || (topics.query.isSuccess && topics.items.length === 0);
  const objectivesEmpty = !wantsObjectives || (objectives.query.isSuccess && objectives.items.length === 0);
  const nothing = topicsEmpty && objectivesEmpty;

  return (
    <View style={{ gap: spacing[3] }}>
      {!wantsTopics ? null : topics.query.isPending ? (
        <ActivityIndicator />
      ) : topics.query.isError ? (
        <Failed error={topics.query.error} onRetry={() => void topics.query.refetch()} />
      ) : topics.items.length > 0 ? (
        <Choices title={t('mobile.curriculum.browse.topics')}>
          {topics.items.map((item) => {
            const hint = topicHint(item);
            return hint !== 'none' ? (
              <Row key={item.id} label={pickText(item.title, locale)} hint={t(HINT[hint])} onPress={() => onOpen(item)} />
            ) : (
              <Text key={item.id} variant="caption" accessibilityLabel={`${pickText(item.title, locale)}. ${t('mobile.curriculum.browse.emptyTopic')}`}>
                {pickText(item.title, locale)}
              </Text>
            );
          })}
          {topics.query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.curriculum.more')} loading={topics.query.isFetchingNextPage} onPress={() => void topics.query.fetchNextPage()} /> : null}
        </Choices>
      ) : null}

      {wantsObjectives ? (
        objectives.query.isPending ? (
          <ActivityIndicator />
        ) : objectives.query.isError ? (
          <Failed error={objectives.query.error} onRetry={() => void objectives.query.refetch()} />
        ) : objectives.items.length > 0 ? (
          <Choices title={t('mobile.curriculum.browse.objectives')}>
            {objectives.items.map((objective) => {
              const { code, text } = objectiveLine(objective, locale);
              return (
                <Row key={objective.id} label={[code, text].filter(Boolean).join('. ')} onPress={() => onPick(objective)}>
                  {code ? <Text variant="caption">{code}</Text> : null}
                  <Text variant="label">{text}</Text>
                </Row>
              );
            })}
            {objectives.query.hasNextPage ? (
              <Button fullWidth={false} variant="ghost" label={t('mobile.curriculum.more')} loading={objectives.query.isFetchingNextPage} onPress={() => void objectives.query.fetchNextPage()} />
            ) : null}
          </Choices>
        ) : null
      ) : null}

      {nothing ? <Empty text={t('mobile.curriculum.browse.noTopics')} /> : null}
    </View>
  );
}

function Choices({ title, children }: { title: string; children: React.ReactNode }) {
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[2] }}>
      <Text variant="label" accessibilityRole="header">
        {title}
      </Text>
      {children}
    </View>
  );
}

/** A row to open or choose: at least the minimum touch height, said as a button with what it opens. */
function Row({ label, hint, onPress, children }: { label: string; hint?: string | undefined; onPress: () => void; children?: React.ReactNode }) {
  const { colors, spacing, minTouchTarget, radiusRoles } = useAppTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      {...(hint ? { accessibilityHint: hint } : {})}
      onPress={onPress}
      style={{
        minHeight: minTouchTarget,
        justifyContent: 'center',
        gap: 2,
        paddingHorizontal: spacing[4],
        paddingVertical: spacing[2],
        borderRadius: radiusRoles.card,
        borderWidth: 1,
        borderColor: colors.border,
        backgroundColor: colors.card,
      }}>
      {children ?? <Text variant="label">{label}</Text>}
    </Pressable>
  );
}

function Empty({ text }: { text: string }) {
  return (
    <Text variant="caption" accessibilityRole="alert">
      {text}
    </Text>
  );
}

function Failed({ error, onRetry }: { error: unknown; onRetry: () => void }) {
  const t = useTranslations();
  return <ProblemBanner error={error} fallbackTitle={t('mobile.curriculum.browse.failedTitle')} fallbackBody={t('mobile.curriculum.tryAgain')} onRetry={onRetry} />;
}

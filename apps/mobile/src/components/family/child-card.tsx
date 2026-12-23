import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Avatar } from '@/components/avatar';
import { Button, Card, Notice, Tag, TagRow, Text } from '@/components/ui';
import type { MyChild, PendingLink } from '@/lib/family/queries';
import { initialsOf } from '@/lib/people/avatar';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { teacherNames } from '@school/validation/family';

/**
 * One child: picture and name only, how the adult is linked, and per school the classes (as tags) and teachers the link allows. No
 * roster data, nothing about other children. Points open as a small button; an open consent decision is a warning row that says
 * what it is about and leads to it, a settled one a calm tag.
 */
export function ChildCard({
  child,
  consent,
  onReviewConsent,
  onOpenPoints,
}: {
  child: MyChild;
  /** Opens the child's points (school and home) when the link allows seeing or giving them. */
  onOpenPoints?: () => void;
  /** "needed" shows the way to the decision, "done" a calm confirmation, null nothing (not loaded). */
  consent: 'needed' | 'done' | null;
  onReviewConsent: () => void;
}) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const points = onOpenPoints && (child.permissions.canViewAcademics || child.permissions.canAwardPoints);
  return (
    <Card accessibilityLabel={child.displayName} style={{ padding: spacing[4], gap: spacing[3] }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
        <Avatar mediaId={child.avatar?.id} name={child.displayName} seed={child.studentId} config={child.avatarConfig} size={56} />
        <View style={{ flex: 1, gap: 2 }}>
          <Text variant="title2">{child.displayName}</Text>
          <Text variant="caption">{t('mobile.family.linkedAs', { relationship: t(`family.relationship.${child.relationshipType}`) })}</Text>
        </View>
      </View>

      {child.schools.map((school) => {
        const teachers = teacherNames(school);
        return (
          <View key={school.schoolId} style={{ gap: spacing[2], paddingTop: spacing[3], borderTopWidth: 1, borderTopColor: colors.border }}>
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
              <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
                <SymbolView name={{ ios: 'graduationcap.fill', android: 'school', web: 'school' } as SymbolViewProps['name']} size={16} tintColor={colors.foreground} />
              </View>
              <Text variant="label" style={{ flex: 1 }}>
                {school.schoolName}
              </Text>
            </View>
            {!child.permissions.canViewAcademics ? (
              <Text variant="caption">{t('family.noAcademics')}</Text>
            ) : school.classes.length === 0 ? (
              <Text variant="caption">{t('family.noClasses')}</Text>
            ) : (
              <TagRow>
                {school.classes.map((cls) => (
                  <Tag key={cls.classId ?? cls.name} tone="primary" label={`${cls.icon ? `${cls.icon} ` : ''}${cls.name}`} />
                ))}
              </TagRow>
            )}
            {teachers.length > 0 ? <Text variant="callout" tone="muted">{t('family.teachers', { names: teachers.join(', ') })}</Text> : null}
          </View>
        );
      })}

      {consent === 'needed' ? (
        <NeedsAnswer title={t('family.consentNeeded')} action={t('family.consentReview')} onPress={onReviewConsent} />
      ) : consent === 'done' ? (
        <View style={{ alignSelf: 'flex-start' }}>
          <Tag tone="success" label={t('family.consentUpToDate')} />
        </View>
      ) : null}

      {points ? (
        <Button
          variant="secondary"
          size="medium"
          label={t('mobile.points.child.open')}
          onPress={onOpenPoints}
        />
      ) : null}
    </Card>
  );
}

/**
 * Something that waits for the adult's answer (an open consent decision): a warning notice that says what it is about and leads to
 * it, the whole notice being the button. The colour only helps; the words and the icon carry the meaning.
 */
export function NeedsAnswer({ title, action, onPress }: { title: string; action: string; onPress: () => void }) {
  const { colors } = useAppTheme();
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={`${title}. ${action}`} onPress={onPress}>
      <Notice
        tone="warning"
        title={title}
        action={
          <Text variant="label" style={{ color: colors.warning }}>
            {action}
          </Text>
        }
      />
    </Pressable>
  );
}

/** A connection request the school has not confirmed yet: calm, first name only. */
export function PendingCard({ link }: { link: PendingLink }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  return (
    <View
      style={{
        gap: spacing[2],
        padding: spacing[4],
        borderRadius: radiusRoles.card,
        borderWidth: 1,
        borderColor: colors.warningFill,
        backgroundColor: colors.card,
      }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{ width: 40, height: 40, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primarySoft }}>
          <Text variant="label" dense style={{ color: colors.brand }}>
            {initialsOf(link.childFirstName, 1) || '?'}
          </Text>
        </View>
        <View style={{ flex: 1, gap: spacing[1] }}>
          <Text variant="heading">{link.childFirstName}</Text>
          <View style={{ alignSelf: 'flex-start' }}>
            <Tag tone="warning" label={t('family.pendingStatus')} />
          </View>
        </View>
      </View>
      <Text variant="callout" tone="muted">
        {link.schoolName
          ? t('family.pendingBody', { school: link.schoolName, child: link.childFirstName })
          : t('family.pendingBodyNoSchool', { child: link.childFirstName })}
      </Text>
    </View>
  );
}

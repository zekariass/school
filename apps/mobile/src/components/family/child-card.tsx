import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Avatar } from '@/components/avatar';
import { Button, Card, Tag, TagRow, Text } from '@/components/ui';
import type { MyChild, PendingLink } from '@/lib/family/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { teacherNames } from '@school/validation/family';

/**
 * One child: picture and name only, how the adult is linked, and per school the classes (as tags) and teachers the link allows. No
 * roster data, nothing about other children. Points open as a small button; an open consent decision is a warning row that says
 * what it is about and leads to it, a settled one a calm line.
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
    <Card accessibilityLabel={child.displayName} style={{ padding: spacing[4] }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
        <Avatar mediaId={child.avatar?.id} name={child.displayName} seed={child.studentId} config={child.avatarConfig} size={56} />
        <View style={{ flex: 1, gap: 2 }}>
          <Text variant="heading">{child.displayName}</Text>
          <Text variant="caption">{t('mobile.family.linkedAs', { relationship: t(`family.relationship.${child.relationshipType}`) })}</Text>
        </View>
        {points ? <Button variant="ghost" fullWidth={false} label={t('mobile.points.child.open')} onPress={onOpenPoints} /> : null}
      </View>

      {child.schools.map((school) => {
        const teachers = teacherNames(school);
        return (
          <View key={school.schoolId} style={{ gap: spacing[2], paddingTop: spacing[3], borderTopWidth: 1, borderTopColor: colors.border }}>
            <Text variant="label">{school.schoolName}</Text>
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
            {teachers.length > 0 ? <Text variant="caption">{t('family.teachers', { names: teachers.join(', ') })}</Text> : null}
          </View>
        );
      })}

      {consent === 'needed' ? (
        <NeedsAnswer title={t('family.consentNeeded')} action={t('family.consentReview')} onPress={onReviewConsent} />
      ) : consent === 'done' ? (
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
            <SymbolView name={{ ios: 'checkmark.circle.fill', android: 'check_circle', web: 'check_circle' } as SymbolViewProps['name']} size={16} tintColor={colors.success} />
          </View>
          <Text variant="caption">{t('family.consentUpToDate')}</Text>
        </View>
      ) : null}
    </Card>
  );
}

/**
 * Something that waits for the adult's answer (an open consent decision): a row with a warning edge and icon, the sentence and the
 * action word, opening the decision. The colour only helps; the words carry the meaning.
 */
export function NeedsAnswer({ title, action, onPress }: { title: string; action: string; onPress: () => void }) {
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${title}. ${action}`}
      onPress={onPress}
      style={{ minHeight: minTouchTarget + 8, flexDirection: 'row', alignItems: 'center', gap: spacing[3], paddingHorizontal: spacing[4], paddingVertical: spacing[3], borderRadius: radii.xl, borderWidth: 1, borderColor: colors.warning, backgroundColor: colors.card }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <SymbolView name={{ ios: 'exclamationmark.triangle.fill', android: 'warning', web: 'warning' } as SymbolViewProps['name']} size={20} tintColor={colors.warning} />
      </View>
      <View style={{ flex: 1, gap: 2 }}>
        <Text variant="label">{title}</Text>
        <Text variant="caption" tone="primary">
          {action}
        </Text>
      </View>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' } as SymbolViewProps['name']} size={14} tintColor={colors.mutedForeground} />
      </View>
    </Pressable>
  );
}

/** A connection request the school has not confirmed yet: calm, first name only. */
export function PendingCard({ link }: { link: PendingLink }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  return (
    <Card style={{ borderWidth: 1, borderStyle: 'dashed', borderColor: colors.border, boxShadow: undefined }}>
      <View style={{ gap: spacing[1] }}>
        <Text variant="heading">{link.childFirstName}</Text>
        <Text variant="label">{t('family.pendingStatus')}</Text>
        <Text tone="muted">
          {link.schoolName
            ? t('family.pendingBody', { school: link.schoolName, child: link.childFirstName })
            : t('family.pendingBodyNoSchool', { child: link.childFirstName })}
        </Text>
      </View>
    </Card>
  );
}

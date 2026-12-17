import { useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Chips } from '@/components/feed/chips';
import { ItemList } from '@/components/portfolio/item-list';
import { useMyClasses } from '@/lib/people/queries';
import { useShowcase } from '@/lib/portfolio/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** Featured work of the school or of one of the caller's classes, exactly as the API lists it for this viewer. */
export default function Showcase() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { schoolId, classId } = useLocalSearchParams<{ schoolId: string; classId?: string }>();
  const classes = useMyClasses();
  const [picked, setPicked] = useState(classId ?? '');
  const { query, items } = useShowcase(schoolId, picked || null);
  const mine = (classes.data ?? []).filter((cls) => cls.schoolId === schoolId);

  return (
    <ItemList
      query={query}
      items={items}
      showStudent
      edges={['bottom']}
      header={
        <View style={{ paddingBottom: spacing[2] }}>
          <Chips
            accessibilityLabel={t('mobile.portfolio.showcase.choose')}
            value={picked}
            onChange={setPicked}
            chips={[{ value: '', label: t('mobile.portfolio.showcase.school') }, ...mine.map((cls) => ({ value: cls.id, label: cls.name }))]}
          />
        </View>
      }
      empty={{ icon: { ios: 'star', android: 'star' }, title: t('mobile.portfolio.showcase.emptyTitle'), body: t('mobile.portfolio.showcase.emptyBody') }}
    />
  );
}

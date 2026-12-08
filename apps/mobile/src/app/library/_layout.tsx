import { Stack } from 'expo-router';
import { useTranslations } from 'use-intl';

import { HeaderBack } from '@/components/header-back';
import { useStackHeader } from '@/components/use-stack-header';

/** The digital library (M19): browse, one resource, one collection. Reading only. */
export default function LibraryStack() {
  const t = useTranslations();
  const header = useStackHeader();
  return (
    <Stack screenOptions={{ ...header, title: '', headerLeft: () => <HeaderBack /> }}>
      <Stack.Screen name="index" options={{ title: t('mobile.library.title') }} />
      <Stack.Screen name="resource/[resourceId]" options={{ title: t('mobile.library.resourceTitle') }} />
      <Stack.Screen name="collection/[collectionId]" options={{ title: t('mobile.library.collectionTitle') }} />
    </Stack>
  );
}

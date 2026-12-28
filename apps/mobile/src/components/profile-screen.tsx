import { router } from 'expo-router';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useMe } from '@/lib/auth/use-me';
import { ROLE_LABEL_KEY, type Role } from '@/lib/session/roles';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Avatar } from './avatar';
import { LibraryEntry } from './library/entry';
import { MyDocumentsEntry } from './reportcards/entries';
import { TabHeader } from './tab-header';
import { Button, ListGroup, ListRow, Screen } from './ui';

const MEMBERSHIP_OF_ROLE = { teacher: 'TEACHER', student: 'STUDENT', guardian: 'GUARDIAN' } as const;

/** Profile tab shared by every role: who is signed in, their school, Settings and sign out. */
export function ProfileScreen({ role }: { role: Role }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { preview, signOut } = useSession();
  const me = useMe();

  if (preview || !me.data) {
    return (
      <Screen contentStyle={{ gap: spacing[4], paddingTop: spacing[1] }}>
        <TabHeader title={t(ROLE_LABEL_KEY[role])} subtitle={t('mobile.empty.profile.body')} />
        <ListGroup>
          <ListRow icon={{ ios: 'gearshape.fill', android: 'settings', web: 'settings' }} title={t('nav.settings')} onPress={() => router.push('/settings')} />
        </ListGroup>
      </Screen>
    );
  }

  const profile = me.data;
  const schools = [
    ...new Set(
      profile.memberships.filter((membership) => membership.type === MEMBERSHIP_OF_ROLE[role]).map((membership) => membership.schoolName),
    ),
  ];

  return (
    <Screen scroll contentStyle={{ gap: spacing[5], paddingTop: spacing[1] }}>
      <TabHeader
        title={profile.displayName}
        subtitle={t(ROLE_LABEL_KEY[role])}
        leading={
          <Avatar
            mediaId={profile.avatar?.id}
            name={profile.displayName}
            seed={profile.id}
            size={40}
            accessibilityLabel={t('media.avatar.alt', { name: profile.displayName })}
          />
        }
      />

      {schools.length > 0 ? (
        <ListGroup label={t(schools.length > 1 ? 'mobile.profile.schools' : 'mobile.profile.school')}>
          {schools.map((name) => (
            <ListRow key={name} icon={{ ios: 'graduationcap.fill', android: 'school', web: 'school' }} title={name} />
          ))}
        </ListGroup>
      ) : null}

      <View style={{ gap: spacing[3] }}>
        {role === 'student' ? <MyDocumentsEntry /> : null}
        <LibraryEntry />
        <ListGroup>
          <ListRow icon={{ ios: 'gearshape.fill', android: 'settings', web: 'settings' }} title={t('nav.settings')} onPress={() => router.push('/settings')} />
        </ListGroup>
      </View>

      <Button variant="destructive" label={t('auth.signOut')} onPress={() => void signOut()} />
    </Screen>
  );
}

import type { SymbolViewProps } from 'expo-symbols';
import type { ReactNode } from 'react';
import { View } from 'react-native';

import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { AnnouncementsButton } from './announcements/announcements-button';
import { ScreenBand } from './band';
import { NotificationBell } from './notification-bell';

/**
 * The top of the tab screens (the tab groups have no navigation header). With a `title` it is the brand band (the soft look): a
 * rounded block in the primary colour with soft circles, the section icon in a light tile, a bold rounded title in white, one line
 * of help, and the announcements button and notification bell at its end. With a `leading` picture (the profile) the picture and
 * the buttons share the top line and the name sits below. Without a title, just the two buttons. The buttons are hidden in the
 * developer preview, which has no account behind it.
 */
export function TabHeader(props: { title?: string; subtitle?: string | null; overline?: string | null; icon?: SymbolViewProps['name']; leading?: ReactNode } = {}) {
  const { preview } = useSession();
  const { colors } = useAppTheme();
  if (props.title) {
    return (
      <ScreenBand
        title={props.title}
        subtitle={props.subtitle}
        overline={props.overline}
        icon={props.leading ? undefined : props.icon}
        leading={props.leading}
        background={colors.primary}
        foreground={colors.primaryForeground}
        trailing={
          preview ? null : (
            <>
              <AnnouncementsButton onBand />
              <NotificationBell onBand />
            </>
          )
        }
      />
    );
  }
  if (preview) return null;
  return (
    <View style={{ flexDirection: 'row', justifyContent: 'flex-end', marginBottom: -8 }}>
      <AnnouncementsButton />
      <NotificationBell />
    </View>
  );
}

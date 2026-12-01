import type { SymbolViewProps } from 'expo-symbols';
import type { ReactNode } from 'react';
import { View } from 'react-native';

import { useSession } from '@/lib/session/session-provider';

import { AnnouncementsButton } from './announcements/announcements-button';
import { ScreenBand } from './band';
import { NotificationBell } from './notification-bell';

/**
 * The top of the tab screens (the tab groups have no navigation header). With a `title` it is the screen's band (title, one
 * line of help, and the announcements button and notification bell at its end); without, just the two buttons. The buttons
 * are hidden in the developer preview, which has no account behind it.
 */
export function TabHeader(props: { title?: string; subtitle?: string | null; icon?: SymbolViewProps['name']; leading?: ReactNode } = {}) {
  const { preview } = useSession();
  if (props.title) {
    return (
      <ScreenBand
        title={props.title}
        subtitle={props.subtitle}
        icon={props.icon}
        leading={props.leading}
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

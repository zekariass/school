import type { SymbolViewProps } from 'expo-symbols';
import type { ReactNode } from 'react';
import { View } from 'react-native';

import { useSession } from '@/lib/session/session-provider';

import { AnnouncementsButton } from './announcements/announcements-button';
import { ScreenBand } from './band';
import { NotificationBell } from './notification-bell';

/**
 * The top of the tab screens (the tab groups have no navigation header). With a `title` it is a plain header (an optional overline,
 * a bold 30 pt title, one line of help, and the announcements button and notification bell at its end, no coloured band); without,
 * just the two buttons. The `icon` is accepted for the callers' sake but not drawn: tab roots have no icon tile. The buttons are
 * hidden in the developer preview, which has no account behind it.
 */
export function TabHeader(props: { title?: string; subtitle?: string | null; overline?: string | null; icon?: SymbolViewProps['name']; leading?: ReactNode } = {}) {
  const { preview } = useSession();
  if (props.title) {
    return (
      <ScreenBand
        title={props.title}
        subtitle={props.subtitle}
        overline={props.overline}
        leading={props.leading}
        trailing={
          preview ? null : (
            <>
              <AnnouncementsButton />
              <NotificationBell />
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

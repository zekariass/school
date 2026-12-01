import { AnnouncementsLink } from "@/components/announcements/announcements-link";
import { CalendarToggle } from "@/components/calendar-toggle";
import { LocaleSwitcher } from "@/components/locale-switcher";
import { MessagesLink } from "@/components/messaging/messages-link";
import { NotificationBell } from "@/components/notifications/notification-bell";
import { ThemeToggle } from "@/components/theme-toggle";
import { UserMenu } from "@/components/user-menu";

/**
 * Language, calendar and theme controls for the public top bars; once signed in they move into the account menu
 * (`PreferenceMenu`) beside the notification bell.
 * `compact` leaves out the announcements and messages shortcuts for a bar whose own navigation already carries them.
 */
export function HeaderControls({ user, compact = false }: { user?: { name: string; detail?: string }; compact?: boolean }) {
  return (
    <div className="flex items-center gap-1">
      {user ? null : <LocaleSwitcher />}
      {user ? null : <CalendarToggle />}
      {user ? null : <ThemeToggle />}
      {user && !compact ? <AnnouncementsLink /> : null}
      {user && !compact ? <MessagesLink /> : null}
      {user ? <NotificationBell /> : null}
      {user ? <UserMenu name={user.name} detail={user.detail} /> : null}
    </div>
  );
}

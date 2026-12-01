"use client";

import { CalendarDaysIcon, LanguagesIcon, MonitorIcon, MoonIcon, SunIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { SUPPORTED_LOCALES } from "@school/i18n/locales";
import { useCalendarPreference } from "@/components/calendar-preference";
import { useTheme } from "@/components/theme-provider";
import {
  DropdownMenuItem,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuSub,
  DropdownMenuSubContent,
  DropdownMenuSubTrigger,
} from "@/components/ui/dropdown-menu";
import { Link, usePathname } from "@/i18n/navigation";
import { isCalendarPreference } from "@/lib/format-instant";
import { isThemePreference } from "@/lib/theme";
import { cn } from "@/lib/utils";

/**
 * Language, calendar and theme as three sub-menus of the account menu, so the signed-in top bar keeps room for the
 * navigation. The calendar choice is offered only where the country has more than one calendar (D42).
 */
export function PreferenceMenu() {
  const tLocale = useTranslations("locale");
  const tCalendar = useTranslations("calendar");
  const tTheme = useTranslations("theme");
  const locale = useLocale();
  const pathname = usePathname();
  const { calendar, calendars, setCalendar } = useCalendarPreference();
  const { theme, setTheme } = useTheme();
  return (
    <>
      <DropdownMenuSub>
        <DropdownMenuSubTrigger className="min-h-10 gap-2 rounded-lg" data-testid="language-menu">
          <LanguagesIcon className="size-4" aria-hidden />
          {tLocale("label")}
        </DropdownMenuSubTrigger>
        <DropdownMenuSubContent className="min-w-40 rounded-xl p-1.5">
          {SUPPORTED_LOCALES.map((l) => (
            <DropdownMenuItem key={l.code} asChild className="min-h-10 rounded-lg">
              <Link
                href={pathname}
                locale={l.code}
                lang={l.code}
                hrefLang={l.code}
                className={cn(l.code === locale && "font-semibold")}
                aria-current={l.code === locale ? "true" : undefined}
              >
                {l.nativeName}
              </Link>
            </DropdownMenuItem>
          ))}
        </DropdownMenuSubContent>
      </DropdownMenuSub>
      {calendars.length >= 2 ? (
        <DropdownMenuSub>
          <DropdownMenuSubTrigger className="min-h-10 gap-2 rounded-lg">
            <CalendarDaysIcon className="size-4" aria-hidden />
            {tCalendar("label")}
          </DropdownMenuSubTrigger>
          <DropdownMenuSubContent className="min-w-44 rounded-xl p-1.5">
            <DropdownMenuRadioGroup value={calendar} onValueChange={(value) => isCalendarPreference(value) && setCalendar(value)}>
              {calendars.map((value) => (
                <DropdownMenuRadioItem key={value} value={value} className="min-h-10 rounded-lg">
                  {tCalendar(value)}
                </DropdownMenuRadioItem>
              ))}
            </DropdownMenuRadioGroup>
          </DropdownMenuSubContent>
        </DropdownMenuSub>
      ) : null}
      <DropdownMenuSub>
        <DropdownMenuSubTrigger className="min-h-10 gap-2 rounded-lg">
          <SunIcon className="size-4 dark:hidden" aria-hidden />
          <MoonIcon className="hidden size-4 dark:block" aria-hidden />
          {tTheme("label")}
        </DropdownMenuSubTrigger>
        <DropdownMenuSubContent className="min-w-40 rounded-xl p-1.5">
          <DropdownMenuRadioGroup value={theme} onValueChange={(value) => isThemePreference(value) && setTheme(value)}>
            <DropdownMenuRadioItem value="light" className="min-h-10 rounded-lg">
              <SunIcon aria-hidden /> {tTheme("light")}
            </DropdownMenuRadioItem>
            <DropdownMenuRadioItem value="dark" className="min-h-10 rounded-lg">
              <MoonIcon aria-hidden /> {tTheme("dark")}
            </DropdownMenuRadioItem>
            <DropdownMenuRadioItem value="system" className="min-h-10 rounded-lg">
              <MonitorIcon aria-hidden /> {tTheme("system")}
            </DropdownMenuRadioItem>
          </DropdownMenuRadioGroup>
        </DropdownMenuSubContent>
      </DropdownMenuSub>
    </>
  );
}

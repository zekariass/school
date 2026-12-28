"use client";

import { useQuery } from "@tanstack/react-query";
import { BriefcaseIcon, CalendarClockIcon, ChevronDownIcon, GraduationCapIcon, LifeBuoyIcon, LogOutIcon, UserRoundPenIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { PreferenceMenu } from "@/components/preference-menu";
import { useDirectoryCapabilities } from "@/components/tutor-directory/gate";
import { Link } from "@/i18n/navigation";
import { useSignOut } from "@/components/use-sign-out";
import { showsDirectoryEntry } from "@/lib/tutor-directory/view";
import { TUTOR_GC_MS, fetchCapabilities, tk } from "@/lib/tutors/queries";
import { tutorGate } from "@/lib/tutors/view";

/** The first letter of a name, for the round avatar (works for any script; an empty name gives a neutral dot). */
function initialOf(name: string): string {
  return Array.from(name.trim())[0]?.toUpperCase() ?? "•";
}

/** The signed-in user: a round avatar with the name and role, and the account menu with sign-out, for every top bar. */
export function UserMenu({ name, detail }: { name: string; detail?: string }) {
  const t = useTranslations("auth");
  const tAccount = useTranslations("account");
  const tNav = useTranslations("nav");
  const locale = useLocale();
  const [open, setOpen] = useState(false);
  const { pending, signOut, dialog } = useSignOut(locale);

  return (
    // The menu gives way while a question about signing out is on screen.
    <>
      <DropdownMenu open={open && dialog === null} onOpenChange={setOpen}>
        <DropdownMenuTrigger asChild>
          <Button variant="ghost" className="h-12 max-w-60 gap-2.5 rounded-md px-1.5 text-foreground sm:ps-1.5 sm:pe-3" aria-label={t("accountMenu")}>
            <span aria-hidden className="grid size-9 shrink-0 place-items-center rounded-lg bg-primary-soft text-sm font-bold text-brand">
              {initialOf(name)}
            </span>
            <span className="hidden min-w-0 flex-col items-start text-start leading-tight md:flex">
              <span className="max-w-36 truncate text-sm font-bold">{name}</span>
              {detail ? <span className="max-w-36 truncate text-xs font-normal text-muted-foreground">{detail}</span> : null}
            </span>
            <ChevronDownIcon className="hidden size-4 shrink-0 opacity-60 md:block" aria-hidden />
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end" className="min-w-56 rounded-lg p-1.5">
          <DropdownMenuLabel className="flex flex-col gap-0.5">
            <span className="truncate font-semibold">{name}</span>
            {detail ? <span className="truncate text-xs font-normal text-muted-foreground">{detail}</span> : null}
          </DropdownMenuLabel>
          <DropdownMenuSeparator />
          <DropdownMenuItem asChild className="min-h-10 gap-2 rounded-md">
            <Link href="/calendar" data-testid="calendar-link">
              <CalendarClockIcon className="size-4" aria-hidden />
              {tNav("calendar")}
            </Link>
          </DropdownMenuItem>
          <TutorsMenuItem />
          <TutorAreaMenuItem />
          <DropdownMenuItem asChild className="min-h-10 gap-2 rounded-md">
            <Link href="/account">
              <UserRoundPenIcon className="size-4" aria-hidden />
              {tAccount("link")}
            </Link>
          </DropdownMenuItem>
          <DropdownMenuItem asChild className="min-h-10 gap-2 rounded-md">
            <Link href="/safety" data-testid="safety-link">
              <LifeBuoyIcon className="size-4" aria-hidden />
              {tNav("safety")}
            </Link>
          </DropdownMenuItem>
          <DropdownMenuSeparator />
          <PreferenceMenu />
          <DropdownMenuSeparator />
          <DropdownMenuItem
            className="min-h-10 gap-2 rounded-md"
            disabled={pending}
            onSelect={(event) => {
              event.preventDefault();
              signOut();
            }}
          >
            <LogOutIcon className="size-4" aria-hidden />
            {t("signOut")}
          </DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenu>
      {dialog}
    </>
  );
}

/**
 * "Tutors" in the account menu: the way into the tutors area (find a tutor, group classes, saved, my children) for a verified
 * adult. It is drawn only when `GET /tutor-directory/capabilities` says the directory is on and this person may use it: a
 * student's or an unverified account, and a country where it is off, see nothing. The menu's content exists only while open, so
 * the capabilities are asked for when somebody opens it (and kept for a few minutes).
 */
function TutorsMenuItem() {
  const t = useTranslations("tutoring");
  const capabilities = useDirectoryCapabilities();
  if (!showsDirectoryEntry(capabilities.data)) return null;
  return (
    <DropdownMenuItem asChild className="min-h-10 gap-2 rounded-md">
      <Link href="/tutor-directory" data-testid="tutors-link">
        <GraduationCapIcon className="size-4" aria-hidden />
        {t("nav")}
      </Link>
    </DropdownMenuItem>
  );
}

/**
 * "My tutor area" in the account menu, for somebody who already has a tutor profile (`GET /tutors/capabilities`): without it a
 * tutor who is not also a parent or school member had to find the card on the account page. Anyone who may create a profile still
 * finds that card there; the query is shared with it.
 */
function TutorAreaMenuItem() {
  const t = useTranslations("tutors.entry");
  const capabilities = useQuery({ queryKey: tk.capabilities, queryFn: fetchCapabilities, gcTime: TUTOR_GC_MS, retry: false });
  if (tutorGate(capabilities.data) !== "profile") return null;
  return (
    <DropdownMenuItem asChild className="min-h-10 gap-2 rounded-md">
      <Link href="/tutor" data-testid="tutor-area-link">
        <BriefcaseIcon className="size-4" aria-hidden />
        {t("menu")}
      </Link>
    </DropdownMenuItem>
  );
}

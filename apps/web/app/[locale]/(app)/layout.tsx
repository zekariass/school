import { Suspense } from "react";
import { userPlaces } from "@school/validation/country";
import { PasswordChangeRequired } from "@/components/account/password-change-required";
import { UserPlaceProvider } from "@/components/display-place";
import { RealtimeMount } from "@/components/notifications/realtime-mount";
import { SecondFactorGate } from "@/components/second-factor/second-factor-gate";
import { StepUpProvider } from "@/components/second-factor/step-up-provider";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession } from "@/lib/server/dal";

/**
 * Everything under (app) needs a valid session. The proxy only checks that a
 * cookie exists; this asks the API (`GET /me`) and sends invalid sessions to
 * sign-in, or shows the change-password step first while `mustChangePassword` is set. The check sits inside Suspense
 * because it reads cookies (cacheComponents).
 */
export default function AppLayout({ children }: LayoutProps<"/[locale]">) {
  return (
    <Suspense fallback={<PageSkeleton />}>
      <SessionGate>{children}</SessionGate>
    </Suspense>
  );
}

async function SessionGate({ children }: { children: React.ReactNode }) {
  const me = await requireSession();
  // An administrator chose this person's password (U-13): they choose their own before any page (the API may refuse every
  // other call until then). The page they asked for opens after the change.
  if (me.mustChangePassword) return <PasswordChangeRequired />;
  // U-51: a role that needs a second factor sets one up first; a session of an account with one proves it first (the API refuses
  // every other call until then).
  if (me.secondFactor?.required && !me.secondFactor.enrolled) return <SecondFactorGate mode="enrol" />;
  if (me.secondFactor?.enrolled && !me.secondFactor.sessionVerified) return <SecondFactorGate mode="verify" />;
  // Zone and calendars of the person and of their schools, from /me (D42): never a constant.
  const { place, schools, preference } = userPlaces(me);
  return (
    <UserPlaceProvider place={place} schools={schools} preference={preference}>
      {/* live notifications for everything signed-in under (app) */}
      <RealtimeMount />
      {/* U-51: a sensitive action that needs a fresh second factor asks for a code here and is sent again */}
      <StepUpProvider>{children}</StepUpProvider>
    </UserPlaceProvider>
  );
}

function PageSkeleton() {
  return (
    <div className="flex min-h-dvh flex-col gap-4 p-4" aria-hidden>
      <Skeleton className="h-16 rounded-2xl" />
      <Skeleton className="h-64 rounded-2xl" />
    </div>
  );
}

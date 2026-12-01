import { ImageIcon, LanguagesIcon, UsersIcon, WifiOffIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EventMock, StoryMock } from "@/components/marketing/mock-cards";

const POINTS = [
  { key: "languages", icon: LanguagesIcon },
  { key: "offline", icon: WifiOffIcon },
  { key: "consent", icon: ImageIcon },
  { key: "family", icon: UsersIcon },
] as const;

/**
 * The page around every public form (sign-in, class code, parent code, invitations): from `lg` a brand-coloured panel with
 * the promise and a picture of the product on the left, the form on the right; on a phone just the form on a soft tinted
 * background. The panel is static content from the message catalogs; it reads nothing about the person.
 */
export function AuthStage({ children }: { children: React.ReactNode }) {
  const t = useTranslations("marketing");
  return (
    <div className="flex flex-1 flex-col lg:flex-row">
      <aside
        data-testid="auth-aside"
        className="relative isolate hidden w-[44%] max-w-2xl shrink-0 flex-col justify-between gap-10 overflow-hidden bg-primary p-10 text-primary-foreground lg:flex xl:p-14"
      >
        <span aria-hidden className="pointer-events-none absolute -end-24 -top-24 -z-10 size-80 rounded-full bg-primary-foreground/10" />
        <span aria-hidden className="pointer-events-none absolute -bottom-32 -start-16 -z-10 size-72 rounded-full bg-primary-foreground/10" />
        <span aria-hidden className="pointer-events-none absolute end-12 top-1/2 -z-10 size-24 rounded-full bg-sunshine-300/25" />
        <div className="max-w-md">
          <p className="text-4xl font-extrabold tracking-tight text-balance xl:text-5xl">{t("headline")}</p>
          <p className="mt-4 text-lg text-primary-foreground/85">{t("valueProposition")}</p>
          <ul className="mt-8 space-y-3">
            {POINTS.map(({ key, icon: Icon }) => (
              <li key={key} className="flex items-center gap-3 font-semibold">
                <span className="grid size-10 shrink-0 place-items-center rounded-full bg-primary-foreground/15">
                  <Icon className="size-5" aria-hidden />
                </span>
                {t(`trust.${key}`)}
              </li>
            ))}
          </ul>
        </div>
        {/* A peek at the product: cut off by the bottom of the panel with a fade, and left out on short screens. */}
        <div aria-hidden className="relative mx-auto -mb-10 hidden w-full max-w-sm px-3 pt-16 min-[1px]:[@media(min-height:760px)]:block xl:-mb-14">
          <div className="relative max-h-64 overflow-hidden rounded-t-3xl">
            <StoryMock className="rounded-b-none border-0" />
            <div className="absolute inset-x-0 bottom-0 h-16 bg-gradient-to-t from-primary to-transparent" />
          </div>
          <EventMock className="absolute start-0 top-2 z-10 max-w-[75%] motion-safe:-rotate-2" />
        </div>
      </aside>
      <main
        id="main"
        className="relative flex flex-1 items-center justify-center overflow-hidden bg-gradient-to-b from-accent/50 via-background to-background px-4 py-10 sm:px-8 lg:bg-none lg:py-14"
      >
        <span aria-hidden className="pointer-events-none absolute -end-16 -top-16 size-56 rounded-full bg-primary/10 lg:hidden" />
        <div className="relative flex w-full flex-col items-center gap-6">{children}</div>
      </main>
    </div>
  );
}

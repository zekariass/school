import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import { EventMock, MessageBubbles, PointsBubble, StoryMock } from "./mock-cards";
import { RolePicker } from "./role-picker";

/** The top of the landing page: the promise, the role picker and a composed picture of the product. */
export function Hero() {
  const t = useTranslations("marketing");
  return (
    <section className="relative isolate overflow-hidden bg-gradient-to-b from-accent/70 via-accent/20 to-background">
      <span aria-hidden className="pointer-events-none absolute -start-24 -top-24 -z-10 size-72 rounded-full bg-primary/10" />
      <span aria-hidden className="pointer-events-none absolute -end-20 top-1/3 -z-10 size-64 rounded-full bg-sunshine-300/30" />
      <span aria-hidden className="pointer-events-none absolute start-1/3 -bottom-24 -z-10 size-56 rounded-full bg-coral-300/20" />
      <div className="mx-auto grid max-w-6xl items-center gap-12 px-4 py-12 sm:py-16 lg:grid-cols-[1.05fr_1fr] lg:gap-10 lg:py-24">
        <div>
          <p className="inline-flex rounded-full bg-card/80 px-4 py-1.5 text-sm font-bold text-primary shadow-xs ring-1 ring-primary/15">{t("hero.eyebrow")}</p>
          <h1 className="mt-5 text-4xl font-extrabold tracking-tight text-balance sm:text-5xl lg:text-6xl lg:leading-[1.05]">{t("headline")}</h1>
          <p className="mt-5 max-w-xl text-lg text-pretty text-muted-foreground sm:text-xl">{t("valueProposition")}</p>
          <div className="mt-8">
            <RolePicker />
          </div>
          <p className="mt-5 text-sm text-muted-foreground">
            {t("hero.parentCode")}{" "}
            <Link href="/connect" className="font-bold text-primary underline-offset-4 hover:underline">
              {t("hero.parentCodeLink")}
            </Link>
          </p>
        </div>
        <div className="relative mx-auto w-full max-w-md lg:ms-auto lg:max-w-lg">
          {/* The padding is the stage for the floating cards: they sit in it and touch only the corners of the story card. */}
          <div className="relative px-4 pt-14 pb-24 sm:px-8 sm:pt-16">
            <StoryMock className="relative z-0" />
            <EventMock className="absolute start-0 top-2 z-10 max-w-[72%] sm:start-1 motion-safe:-rotate-2" />
            <PointsBubble className="absolute start-2 bottom-8 z-10 motion-safe:rotate-2 sm:start-4" />
            <MessageBubbles compact className="absolute end-0 bottom-0 z-10 w-52 sm:-end-2 sm:w-56" />
          </div>
        </div>
      </div>
    </section>
  );
}

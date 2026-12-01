import { CalendarDaysIcon, ClipboardCheckIcon, ImageIcon, MessageCircleIcon, TrophyIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { cn } from "@/lib/utils";
import { AttendanceMock, CalendarMock, EventMock, MessageBubbles, PointsMock, StoryMock } from "./mock-cards";

type Feature = {
  key: "story" | "messages" | "calendar" | "points" | "attendance";
  icon: LucideIcon;
  /** Theme palette classes of the picture panel and of the tag chip. */
  panel: string;
  chip: string;
  visual: React.ReactNode;
};

const FEATURES: Feature[] = [
  {
    key: "story",
    icon: ImageIcon,
    panel: "bg-grape-100 dark:bg-grape-900/40",
    chip: "bg-grape-100 text-grape-700 dark:bg-grape-900/60 dark:text-grape-200",
    visual: <StoryMock className="mx-auto max-w-sm" />,
  },
  {
    key: "messages",
    icon: MessageCircleIcon,
    panel: "bg-sky-100 dark:bg-sky-900/40",
    chip: "bg-sky-100 text-sky-700 dark:bg-sky-900/60 dark:text-sky-200",
    visual: <MessageBubbles className="mx-auto max-w-sm" />,
  },
  {
    key: "calendar",
    icon: CalendarDaysIcon,
    panel: "bg-sunshine-100 dark:bg-sunshine-900/40",
    chip: "bg-sunshine-100 text-sunshine-800 dark:bg-sunshine-900/60 dark:text-sunshine-200",
    visual: <CalendarMock className="mx-auto max-w-sm" />,
  },
  {
    key: "points",
    icon: TrophyIcon,
    panel: "bg-meadow-100 dark:bg-meadow-900/40",
    chip: "bg-meadow-100 text-meadow-800 dark:bg-meadow-900/60 dark:text-meadow-200",
    visual: <PointsMock className="mx-auto max-w-sm" />,
  },
  {
    key: "attendance",
    icon: ClipboardCheckIcon,
    panel: "bg-coral-100 dark:bg-coral-900/40",
    chip: "bg-coral-100 text-coral-700 dark:bg-coral-900/60 dark:text-coral-200",
    visual: <AttendanceMock className="mx-auto max-w-sm" />,
  },
];

/** Five feature rows that alternate image side: a short story on one side, a mock-up of the screen on the other. */
export function Features() {
  const t = useTranslations("marketing.features");
  return (
    <div id="features" className="scroll-mt-20">
      {FEATURES.map((feature, index) => {
        const Icon = feature.icon;
        return (
          <section key={feature.key} aria-labelledby={`feature-${feature.key}`} className="py-10 sm:py-16">
            <div className="mx-auto grid max-w-6xl items-center gap-8 px-4 md:grid-cols-2 md:gap-14">
              <div className={cn(index % 2 === 1 && "md:order-2")}>
                <span className={cn("inline-flex items-center gap-2 rounded-full px-3 py-1 text-sm font-bold", feature.chip)}>
                  <Icon className="size-4" aria-hidden />
                  {t(`${feature.key}.tag`)}
                </span>
                <h2 id={`feature-${feature.key}`} className="mt-4 text-3xl font-extrabold tracking-tight text-balance sm:text-4xl">
                  {t(`${feature.key}.title`)}
                </h2>
                <p className="mt-4 max-w-lg text-lg text-pretty text-muted-foreground">{t(`${feature.key}.body`)}</p>
              </div>
              <div className={cn("relative overflow-hidden rounded-[2rem] p-6 sm:p-10", feature.panel)}>
                <span aria-hidden className="pointer-events-none absolute -end-10 -top-10 size-40 rounded-full bg-card/40" />
                <span aria-hidden className="pointer-events-none absolute -bottom-12 -start-8 size-32 rounded-full bg-card/30" />
                <div className="relative">
                  {feature.visual}
                  {feature.key === "story" ? <EventMock className="mx-auto mt-4 max-w-xs" /> : null}
                </div>
              </div>
            </div>
          </section>
        );
      })}
    </div>
  );
}

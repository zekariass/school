import type { LucideIcon } from "lucide-react";
import { CardDescription, CardHeader, CardTitle } from "@/components/ui/card";

/** The top of a sign-in style card: a soft icon tile beside the page's one h1 and a line of help. The icon is decoration. */
export function AuthCardTitle({ icon: Icon, title, description }: { icon: LucideIcon; title: string; description?: string }) {
  return (
    <CardHeader className="gap-3">
      <div className="flex items-start gap-4">
        <span aria-hidden className="grid size-12 shrink-0 place-items-center rounded-md bg-primary-soft">
          <Icon className="size-6 text-brand" />
        </span>
        <div className="flex min-w-0 flex-col gap-1">
          <CardTitle role="heading" aria-level={1} className="text-title1">
            {title}
          </CardTitle>
          {description ? <CardDescription>{description}</CardDescription> : null}
        </div>
      </div>
    </CardHeader>
  );
}

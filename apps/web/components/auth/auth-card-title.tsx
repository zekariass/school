import type { LucideIcon } from "lucide-react";
import { CardDescription, CardHeader, CardTitle } from "@/components/ui/card";

/** The top of a sign-in style card: a soft icon tile, the page's one h1 and a line of help. The icon is decoration. */
export function AuthCardTitle({ icon: Icon, title, description }: { icon: LucideIcon; title: string; description?: string }) {
  return (
    <CardHeader className="gap-3">
      <span aria-hidden className="grid size-12 place-items-center rounded-2xl bg-accent">
        <Icon className="size-6 text-primary" />
      </span>
      <CardTitle role="heading" aria-level={1} className="text-2xl">
        {title}
      </CardTitle>
      {description ? <CardDescription>{description}</CardDescription> : null}
    </CardHeader>
  );
}

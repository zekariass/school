/** One numbered step of a long form: a card with a round number, the step's title and, when needed, a line of help. */
export function FormCard({ step, title, hint, children }: { step: number; title: string; hint?: string; children: React.ReactNode }) {
  return (
    <section aria-label={title} className="flex flex-col gap-4 rounded-lg border bg-card p-5 sm:p-6">
      <div className="flex flex-col gap-1">
        <h2 className="flex items-center gap-3 font-heading text-heading">
          <span aria-hidden className="grid size-8 shrink-0 place-items-center rounded-full bg-primary text-callout font-bold text-primary-foreground">
            {step}
          </span>
          {title}
        </h2>
        {hint ? <p className="ps-11 text-callout text-muted-foreground">{hint}</p> : null}
      </div>
      {children}
    </section>
  );
}

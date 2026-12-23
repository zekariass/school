"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Link, usePathname } from "@/i18n/navigation";
import { mk } from "@/lib/console/marketplace";
import { activeMarketplacePage, canOpenPage, marketplaceTabs, tutorIdFilter, type MarketplacePage } from "@/lib/console/marketplace-access";
import { fetchCountries, queryKeys } from "@/lib/console/queries";
import { cn } from "@/lib/utils";
import { useConsole } from "./console-context";
import { FormField } from "./form-field";
import { SECTION_ICONS } from "./section-icons";

/**
 * The frame of every marketplace page: nothing at all without the page's permission (the words of an unknown page), else the
 * header with the section's icon and the row of pages. The API checks every call again.
 */
export function MarketplaceFrame({
  page,
  title,
  description,
  size = "wide",
  children,
}: {
  page: MarketplacePage;
  title: string;
  description: string;
  size?: "wide" | "narrow";
  children: React.ReactNode;
}) {
  const { permissions } = useConsole();
  if (!canOpenPage(permissions, page)) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass(size)}>
      <PageHeader icon={SECTION_ICONS.marketplace} title={title} description={description} />
      <MarketplaceNav />
      {children}
    </div>
  );
}

/** The pages of the marketplace as soft pills: one row that scrolls on a phone, each shown only with its permission. */
export function MarketplaceNav() {
  const t = useTranslations("console.marketplace");
  const pathname = usePathname();
  const { permissions } = useConsole();
  const tabs = marketplaceTabs(permissions);
  const current = activeMarketplacePage(pathname);
  if (tabs.length < 2) return null;
  return (
    <nav aria-label={t("tabsLabel")} className="-mx-1 overflow-x-auto px-1" data-testid="marketplace-nav">
      <ul className="flex flex-nowrap gap-1">
        {tabs.map((tab) => {
          const active = tab.id === current;
          return (
            <li key={tab.id} className="shrink-0">
              <Link
                href={tab.href}
                aria-current={active ? "page" : undefined}
                className={cn(
                  "flex min-h-11 items-center rounded-md px-4 text-[0.95rem] transition-colors",
                  active ? "bg-primary-soft font-semibold text-brand" : "font-medium text-muted-foreground hover:bg-raised hover:text-foreground",
                )}
              >
                {t(`tabs.${tab.id}`)}
              </Link>
            </li>
          );
        })}
      </ul>
    </nav>
  );
}

const ANY = "ANY";

/** A country picker over the reference list (public data); `""` is "every country". */
export function CountrySelect({ value, onChange, label, anyLabel, testId }: { value: string; onChange: (code: string) => void; label: string; anyLabel?: string; testId?: string }) {
  const locale = useLocale();
  const countries = useQuery({ queryKey: queryKeys.countries, queryFn: fetchCountries, staleTime: 600_000 });
  return (
    <FormField label={label} className="min-w-56">
      {(props) => (
        <Select value={value === "" ? ANY : value} onValueChange={(next) => onChange(next === ANY ? "" : next)}>
          <SelectTrigger {...props} className="w-full" data-testid={testId}>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {anyLabel ? <SelectItem value={ANY}>{anyLabel}</SelectItem> : null}
            {(countries.data ?? []).map((c) => (
              <SelectItem key={c.code} value={c.code}>
                {c.nameI18n[locale] ?? c.nameI18n.en ?? c.code}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      )}
    </FormField>
  );
}

/**
 * The tutor-id filter of a list: what is typed stays in this field's state and is applied (as a checked UUID, never a name) when the
 * person leaves the field or presses Apply.
 */
export function TutorIdFilter({ onApply }: { onApply: (tutorId: string) => void }) {
  const t = useTranslations("console.marketplace.filters");
  const [text, setText] = useState("");
  const [problem, setProblem] = useState(false);
  function apply() {
    const parsed = tutorIdFilter(text);
    setProblem(parsed === null);
    if (parsed !== null) onApply(parsed);
  }
  return (
    <form
      noValidate
      className="flex flex-wrap items-end gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        apply();
      }}
    >
      <FormField label={t("tutorId")} hint={t("tutorIdHint")} error={problem ? t("tutorIdInvalid") : null} className="min-w-72 flex-1">
        {(props) => <Input {...props} autoComplete="off" spellCheck={false} value={text} onChange={(e) => setText(e.target.value)} onBlur={apply} />}
      </FormField>
      <Button type="submit" variant="outline" className="min-h-11">
        {t("apply")}
      </Button>
    </form>
  );
}

/** After an act: ask again for every marketplace list (a step moves a row from one filter to another). */
export function useRefreshMarketplace() {
  const client = useQueryClient();
  return async () => {
    await client.invalidateQueries({ queryKey: mk.root });
  };
}

/** A label and its value on one line of a row's details. */
export function Fact({ label, children, testId }: { label: string; children: React.ReactNode; testId?: string }) {
  return (
    <div className="flex flex-wrap gap-x-1 text-sm" data-testid={testId}>
      <dt className="text-muted-foreground">{label}:</dt>
      <dd className="font-medium">{children}</dd>
    </div>
  );
}

"use client";

import { useQuery } from "@tanstack/react-query";
import { SearchIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage, hasProblemCode } from "@/lib/console/errors";
import { fetchStudents, sk, type StudentView } from "@/lib/school/queries";
import { useDebounced } from "@/lib/school/use-debounced";

/** One student of the school, found by name. The chosen student is shown as a chip with a button to change. */
export function StudentSelect({
  label,
  value,
  onChange,
  error,
  anyStatus = false,
  hideWhenRefused = false,
}: {
  label: string;
  value: { id: string; name: string } | null;
  onChange: (student: { id: string; name: string } | null) => void;
  error?: string | null;
  /** Also finds students who left or graduated (documents are issued to them too). */
  anyStatus?: boolean;
  /** For a filter: render nothing for a person who may not list students, instead of saying so. */
  hideWhenRefused?: boolean;
}) {
  const t = useTranslations("school.fees.studentSelect");
  const { school } = useSchool();
  const [search, setSearch] = useState("");
  const q = useDebounced(search.trim());
  const results = useQuery({
    queryKey: sk.studentList(school.id, { picker: true, anyStatus, q }),
    queryFn: () => fetchStudents(school.id, { status: anyStatus ? undefined : "ACTIVE", q }, undefined, 20),
    staleTime: 30_000,
    enabled: value === null,
    retry: false,
  });
  // Bursars and finance managers may not list the school's students (they reach one through an invoice).
  const refused = hasProblemCode(results.error, "student.access_denied");
  const items: StudentView[] = results.data?.items ?? [];

  if (value) {
    return (
      <div className="flex flex-col gap-1.5">
        <span className="text-sm leading-none font-medium">{label}</span>
        <div className="flex min-h-11 items-center justify-between gap-2 rounded-xl border bg-card px-3">
          <span className="min-w-0 truncate font-semibold">{value.name}</span>
          <Button type="button" size="icon-sm" variant="ghost" aria-label={t("clear", { name: value.name })} onClick={() => onChange(null)}>
            <XIcon className="size-4" aria-hidden />
          </Button>
        </div>
        {error ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {error}
          </p>
        ) : null}
      </div>
    );
  }

  if (refused) {
    if (hideWhenRefused) return null;
    return (
      <div className="flex flex-col gap-1.5">
        <span className="text-sm leading-none font-medium">{label}</span>
        <p role="status" className="rounded-xl border bg-muted/50 p-3 text-sm text-muted-foreground">
          {t("refused")}
        </p>
        {error ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {error}
          </p>
        ) : null}
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-2">
      <FormField label={label} error={error}>
        {(props) => (
          <div className="relative">
            <SearchIcon className="pointer-events-none absolute start-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" aria-hidden />
            <Input {...props} type="search" className="ps-9" placeholder={t("search")} value={search} onChange={(e) => setSearch(e.target.value)} />
          </div>
        )}
      </FormField>
      <div className="max-h-52 overflow-y-auto rounded-xl border" aria-live="polite">
        {results.isPending ? (
          <p role="status" className="p-3 text-sm text-muted-foreground">
            {t("loading")}
          </p>
        ) : results.isError ? (
          <p role="alert" className="p-3 text-sm text-destructive">
            {errorMessage(results.error, t("failed"))}
          </p>
        ) : items.length === 0 ? (
          <p role="status" className="p-3 text-sm text-muted-foreground">
            {t("none")}
          </p>
        ) : (
          <ul>
            {items.map((student) => (
              <li key={student.id}>
                <button
                  type="button"
                  onClick={() => onChange({ id: student.id, name: student.displayName })}
                  className="flex min-h-11 w-full items-center gap-3 px-3 text-start text-sm font-medium outline-none hover:bg-muted focus-visible:bg-muted"
                >
                  <span className="min-w-0 truncate">{student.displayName}</span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
}

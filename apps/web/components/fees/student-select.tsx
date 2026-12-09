"use client";

import { useQuery } from "@tanstack/react-query";
import { SearchIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { FEES_GC_MS, fetchFeeStudents, fk } from "@/lib/fees/queries";
import { fetchStudents, sk } from "@/lib/school/queries";
import { useDebounced } from "@/lib/school/use-debounced";

interface Found {
  id: string;
  name: string;
  /** Classes and campus, to tell two students of the same name apart. */
  detail?: string;
}

/**
 * One student of the school, found by name. The chosen student is shown as a chip with a button to change.
 * `from="fees"` searches through the fee desk's own picker (`school.fees.read|manage|record`, which a bursar or finance manager holds;
 * they may not list the school's students); the default is the school's student list (`school.students.manage` or a teacher).
 */
export function StudentSelect({
  label,
  value,
  onChange,
  error,
  anyStatus = false,
  from = "school",
}: {
  label: string;
  value: { id: string; name: string } | null;
  onChange: (student: { id: string; name: string } | null) => void;
  error?: string | null;
  /** Also finds students who left or graduated (documents are issued to them too). */
  anyStatus?: boolean;
  from?: "school" | "fees";
}) {
  const t = useTranslations("school.fees.studentSelect");
  const { school } = useSchool();
  const [search, setSearch] = useState("");
  const q = useDebounced(search.trim());
  const results = useQuery({
    gcTime: from === "fees" ? FEES_GC_MS : undefined,
    queryKey:
      from === "fees"
        ? fk.students(school.id, { picker: true, anyStatus, q })
        : sk.studentList(school.id, { picker: true, anyStatus, q }),
    queryFn: async (): Promise<Found[]> => {
      if (from === "fees") {
        const page = await fetchFeeStudents(school.id, { q, includeFormer: anyStatus });
        return page.items.map((s) => ({ id: s.id, name: s.displayName, detail: [s.classLabel, s.campusLabel].filter(Boolean).join(" · ") }));
      }
      const page = await fetchStudents(school.id, { status: anyStatus ? undefined : "ACTIVE", q }, undefined, 20);
      return page.items.map((s) => ({ id: s.id, name: s.displayName }));
    },
    staleTime: 30_000,
    enabled: value === null,
  });
  const items: Found[] = results.data ?? [];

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
                  onClick={() => onChange({ id: student.id, name: student.name })}
                  className="flex min-h-11 w-full items-center gap-3 px-3 text-start text-sm font-medium outline-none hover:bg-muted focus-visible:bg-muted"
                >
                  <span className="min-w-0 truncate">{student.name}</span>
                  {student.detail ? <span className="ms-auto min-w-0 truncate text-xs font-normal text-muted-foreground">{student.detail}</span> : null}
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
}

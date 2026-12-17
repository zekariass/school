"use client";

import { useMutation } from "@tanstack/react-query";
import { DownloadIcon, Loader2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { toast } from "sonner";
import { ErrorNotice } from "@/components/console/states";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { backgroundReportOf } from "@/lib/reports/view";
import { isValidPeriod, type Period } from "@/lib/fees/reports";
import { saveBlob } from "@/lib/points/queries";

/**
 * Downloads one report as a CSV file. The file is made and recorded by the API; nothing of it is kept here (`gcTime: 0`) and
 * the file name never carries a name. A refusal (also 429) is shown in the API's own words.
 */
export function ExportButton({
  fetchFile,
  fileName,
  disabled = false,
  downloadsHref,
}: {
  fetchFile: () => Promise<Blob>;
  fileName: string;
  disabled?: boolean;
  /** The school's Downloads page: offered when the API says the report is too large for a download and names its background twin (413). */
  downloadsHref?: string;
}) {
  const t = useTranslations("school.fees.reports");
  const download = useMutation({
    gcTime: 0,
    mutationFn: async () => saveBlob(await fetchFile(), fileName),
    onSuccess: () => toast.success(t("exported")),
  });
  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center gap-3">
        <Button variant="outline" onClick={() => download.mutate()} disabled={disabled || download.isPending}>
          {download.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : <DownloadIcon className="size-4" aria-hidden />}
          {t("export")}
        </Button>
        <p className="text-sm text-muted-foreground">{t("exportNote")}</p>
      </div>
      {download.isError ? <ErrorNotice message={errorMessage(download.error, t("exportFailed"))} /> : null}
      {download.isError && downloadsHref && download.error instanceof ApiRequestError && backgroundReportOf(download.error.problem) ? (
        <Link href={downloadsHref} className="inline-flex min-h-11 items-center text-sm font-medium text-primary underline underline-offset-4">
          {t("openDownloads")}
        </Link>
      ) : null}
    </div>
  );
}

/** The days a report covers (the school's own dates). Both empty is the API's default. */
export function PeriodFields({ period, onChange }: { period: Period; onChange: (period: Period) => void }) {
  const t = useTranslations("school.fees.reports");
  return (
    <div className="flex flex-col gap-1.5">
      <div className="flex flex-wrap items-end gap-3">
        <label className="flex flex-col gap-1.5 text-sm font-medium">
          {t("from")}
          <Input type="date" value={period.from} max={period.to || undefined} onChange={(e) => onChange({ ...period, from: e.target.value })} className="h-11" />
        </label>
        <label className="flex flex-col gap-1.5 text-sm font-medium">
          {t("to")}
          <Input type="date" value={period.to} min={period.from || undefined} onChange={(e) => onChange({ ...period, to: e.target.value })} className="h-11" />
        </label>
      </div>
      <p className="text-sm text-muted-foreground">{t("rangeHint")}</p>
      {isValidPeriod(period) ? null : (
        <p role="alert" className="text-sm font-medium text-destructive">
          {t("badRange")}
        </p>
      )}
    </div>
  );
}

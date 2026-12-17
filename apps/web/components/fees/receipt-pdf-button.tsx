"use client";

import { useMutation } from "@tanstack/react-query";
import { DownloadIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { downloadReceiptPdf, receiptFileName } from "@/lib/fees/receipt-pdf";
import { saveBlob } from "@/lib/points/queries";

/** "Download PDF" of one receipt, to print or keep. A voided receipt can be downloaded too: its pages say so. */
export function ReceiptPdfButton({ schoolId, receiptId, number }: { schoolId?: string; receiptId: string; number: string }) {
  const t = useTranslations("school.fees.receipt");
  const language = useLocale();
  const download = useMutation({
    mutationFn: async () => saveBlob(await downloadReceiptPdf({ schoolId, receiptId, language }), receiptFileName(number)),
    gcTime: 0,
  });

  return (
    <div className="flex flex-col items-start gap-2">
      <Button className="min-h-11" disabled={download.isPending} onClick={() => download.mutate()}>
        <DownloadIcon className="size-4" aria-hidden />
        {download.isPending ? t("preparingPdf") : t("downloadPdf")}
      </Button>
      {download.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {errorMessage(download.error, t("pdfFailed"))}
        </p>
      ) : null}
    </div>
  );
}

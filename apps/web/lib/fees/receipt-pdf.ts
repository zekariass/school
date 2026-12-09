/**
 * The PDF of a receipt (`GET .../fees/receipts/{id}/pdf`), made by the API on demand for exactly those who may read the
 * receipt. Asked for only on a click, through the BFF, and handed to the browser as a file: never cached or kept.
 */
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";

/** A school's receipt, for its finance staff. */
const staffPdf = async (schoolId: string, receiptId: string, language: string) =>
  unwrap(
    await getBrowserApi().GET("/api/v1/schools/{schoolId}/fees/receipts/{receiptId}/pdf", {
      params: { path: { schoolId, receiptId }, query: { language } },
      parseAs: "blob",
      cache: "no-store",
    }),
  ) as unknown as Blob;

/** A guardian's receipt of their child. */
const familyPdf = async (receiptId: string, language: string) =>
  unwrap(
    await getBrowserApi().GET("/api/v1/me/fees/receipts/{receiptId}/pdf", {
      params: { path: { receiptId }, query: { language } },
      parseAs: "blob",
      cache: "no-store",
    }),
  ) as unknown as Blob;

/** The staff's receipt of a school, or (without `schoolId`) a guardian's receipt of their child. */
export const downloadReceiptPdf = ({ schoolId, receiptId, language }: { schoolId?: string; receiptId: string; language: string }): Promise<Blob> =>
  schoolId ? staffPdf(schoolId, receiptId, language) : familyPdf(receiptId, language);

/** The saved file is named after the receipt number only: never a person. */
export const receiptFileName = (number: string) => `receipt-${number.replace(/[^A-Za-z0-9-]/g, "")}.pdf`;

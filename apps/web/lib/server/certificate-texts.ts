import "server-only";
import { buildCertificateTextTable } from "@/lib/certificates/text-table";
import type { CertificateTextTable } from "@/lib/certificates/texts";

/**
 * The default sentences of a certificate in every language the app has a catalog for (English laid under each, so a missing
 * message reads in English, never as a key): a few hundred bytes, computed on the server, so the browser never loads a catalog
 * for a language it is not showing.
 */
export function certificateTextTable(): CertificateTextTable {
  return buildCertificateTextTable();
}

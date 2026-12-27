"use client";

import { createContext, useContext } from "react";
import type { CertificateTextTable } from "@/lib/certificates/texts";

const TextsContext = createContext<CertificateTextTable | null>(null);

/** Holds the default sentences of a certificate in every catalog language (built on the server, see `CertificateTexts`). */
export function CertificateTextsProvider({ table, children }: { table: CertificateTextTable; children: React.ReactNode }) {
  return <TextsContext.Provider value={table}>{children}</TextsContext.Provider>;
}

export function useCertificateTexts(): CertificateTextTable {
  const table = useContext(TextsContext);
  if (!table) throw new Error("useCertificateTexts needs a CertificateTextsProvider");
  return table;
}

import { certificateTextTable } from "@/lib/server/certificate-texts";
import { CertificateTextsProvider } from "./texts-provider";

/** A server component that hands the certificate's default sentences (every catalog language) to the screens below it. */
export function CertificateTexts({ children }: { children: React.ReactNode }) {
  return <CertificateTextsProvider table={certificateTextTable()}>{children}</CertificateTextsProvider>;
}

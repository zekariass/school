import type { Metadata } from "next";
import { Inter, Noto_Sans_Ethiopic, Schibsted_Grotesk } from "next/font/google";
import { notFound } from "next/navigation";
import { Suspense } from "react";
import { locale as getRootLocale } from "next/root-params";
import { hasLocale } from "next-intl";
import { getMessages, getTimeZone, getTranslations } from "next-intl/server";
import { SUPPORTED_LOCALES } from "@school/i18n/locales";
import { IntlProvider } from "@/components/intl-provider";
import { PerRequest } from "@/components/per-request";
import { Providers } from "@/components/providers";
import { routing } from "@/i18n/routing";
import { THEME_INIT_SCRIPT } from "@/lib/theme";
import "../globals.css";

// Low data: only the files a first paint needs are preloaded. Latin covers English, Afaan Oromo and Somali. The Ethiopic
// file (about 200 KB) is not preloaded, so an English page never fetches it; Amharic text pulls it in through
// `unicode-range` (font-display: swap, with Ethiopic system faces standing in meanwhile, see globals.css).
// New look: Inter for interface and body text, Schibsted Grotesk for headings. Both are variable fonts in one Latin file each
// (every weight the design uses, 400 to 800, from that file), so no weight list is needed and none is downloaded twice.
const inter = Inter({
  variable: "--font-inter",
  subsets: ["latin"],
  display: "swap",
});

const schibstedGrotesk = Schibsted_Grotesk({
  variable: "--font-schibsted",
  subsets: ["latin"],
  display: "swap",
});

const notoSansEthiopic = Noto_Sans_Ethiopic({
  variable: "--font-ethiopic",
  subsets: ["ethiopic"],
  display: "swap",
  preload: false,
});

export function generateStaticParams() {
  return routing.locales.map((locale) => ({ locale }));
}

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("app");
  const name = t("name");
  return {
    title: { default: name, template: `%s | ${name}` },
    description: (await getTranslations("marketing"))("valueProposition"),
  };
}

export default async function RootLayout({ children }: LayoutProps<"/[locale]">) {
  const locale = await getRootLocale();
  if (!hasLocale(routing.locales, locale)) notFound();
  const dir = SUPPORTED_LOCALES.find((l) => l.code === locale)?.dir ?? "ltr";
  const messages = await getMessages();
  const timeZone = await getTimeZone();

  return (
    <html
      lang={locale}
      dir={dir}
      className={`${inter.variable} ${schibstedGrotesk.variable} ${notoSansEthiopic.variable} h-full`}
      suppressHydrationWarning
    >
      <head>
        {/* Allowed by its hash in the Content-Security-Policy (lib/server/csp.ts): keep the text in lib/theme.ts. */}
        <script dangerouslySetInnerHTML={{ __html: THEME_INIT_SCRIPT }} />
      </head>
      <body className="flex min-h-full flex-col">
        <IntlProvider locale={locale} messages={messages} timeZone={timeZone}>
          <Providers>{children}</Providers>
        </IntlProvider>
        {/* Every page answers per request, so the scripts Next.js writes carry the CSP nonce (components/per-request.tsx). */}
        <Suspense fallback={null}>
          <PerRequest />
        </Suspense>
      </body>
    </html>
  );
}

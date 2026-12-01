"use client";

import { NextIntlClientProvider } from "next-intl";
import type { ComponentProps } from "react";
import { intlMessageFallback, reportIntlError } from "@/lib/intl-fallback";

/**
 * The client side of next-intl with the app's missing-message rule. Functions cannot cross from a Server Component
 * into the stock provider, so the root layout renders this one instead and passes the (serializable) messages.
 */
export function IntlProvider(props: ComponentProps<typeof NextIntlClientProvider>) {
  return <NextIntlClientProvider {...props} getMessageFallback={intlMessageFallback} onError={reportIntlError} />;
}

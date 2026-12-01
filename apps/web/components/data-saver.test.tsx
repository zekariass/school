import { messages } from "@school/i18n";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { DataSaverCard } from "@/components/account/data-saver-card";
import { DataSaverContext, type DataSaverValue } from "@/components/data-saver";
import { MediaImage } from "@/components/media/media-image";
import { SaverLink } from "@/components/saver-link";
import { mediaUrlKey, type MediaVariantName } from "@/lib/media/url-cache";

vi.mock("@/i18n/navigation-base", () => ({
  BaseLink: ({ href, prefetch, children }: { href: string; prefetch?: boolean; children: React.ReactNode }) => (
    <a href={href} data-prefetch={String(prefetch)}>
      {children}
    </a>
  ),
}));

const OFF: DataSaverValue = { saver: false, ready: true, choice: null, browserAsks: false, setChoice: () => undefined };
const ON: DataSaverValue = { ...OFF, saver: true, choice: true };

function shell(value: DataSaverValue, children: React.ReactNode, locale: "en" | "am" = "en", client = new QueryClient()) {
  return renderToStaticMarkup(
    <NextIntlClientProvider locale={locale} messages={messages[locale]}>
      <QueryClientProvider client={client}>
        <DataSaverContext.Provider value={value}>{children}</DataSaverContext.Provider>
      </QueryClientProvider>
    </NextIntlClientProvider>,
  );
}

/** A cache that already holds a signed link per variant, so a server render shows the picture it would fetch. */
function cacheWith(mediaId: string, variants: MediaVariantName[]) {
  const client = new QueryClient();
  const expiresAt = new Date(Date.now() + 5 * 60_000).toISOString();
  for (const variant of variants) {
    client.setQueryData(mediaUrlKey(mediaId, variant), { url: `https://files.test/${variant}.jpg`, expiresAt, variant });
  }
  return client;
}

const ALL: MediaVariantName[] = ["THUMB", "SMALL", "MEDIUM"];

function picture(variant: MediaVariantName) {
  return <MediaImage mediaId="m1" variant={variant} alt="A photo" width={100} height={100} />;
}

describe("<MediaImage> and the data saver", () => {
  it.each([
    ["THUMB", "THUMB"],
    ["SMALL", "SMALL"],
    ["MEDIUM", "MEDIUM"],
  ] as const)("normally shows the %s that was asked for (%s)", (requested, expected) => {
    const html = shell(OFF, picture(requested), "en", cacheWith("m1", ALL));
    expect(html).toContain(`https://files.test/${expected}.jpg`);
    expect(html).not.toContain("Load full quality");
  });

  it("lists get THUMB only under the data saver", () => {
    expect(shell(ON, picture("SMALL"), "en", cacheWith("m1", ALL))).toContain("files.test/THUMB.jpg");
    expect(shell(ON, picture("THUMB"), "en", cacheWith("m1", ALL))).toContain("files.test/THUMB.jpg");
  });

  it("a viewer opens SMALL with a Load full quality button", () => {
    const html = shell(ON, picture("MEDIUM"), "en", cacheWith("m1", ALL));
    expect(html).toContain("files.test/SMALL.jpg");
    expect(html).not.toContain("files.test/MEDIUM.jpg");
    expect(html).toContain("Load full quality");
    expect(html).toContain('type="button"');
  });

  it("the button is in Amharic for an Amharic screen", () => {
    expect(shell(ON, picture("MEDIUM"), "am", cacheWith("m1", ALL))).toContain(messages.am.media.dataSaver.loadFull);
  });

  it("asks for nothing before the preference is known", () => {
    const html = shell({ ...OFF, ready: false }, picture("MEDIUM"), "en", cacheWith("m1", ALL));
    expect(html).not.toContain("files.test");
  });

  it("shows the fallback, not a broken picture, for a missing id", () => {
    const html = shell(ON, <MediaImage mediaId={null} variant="MEDIUM" alt="x" width={10} height={10} fallback={<i data-testid="fb" />} />);
    expect(html).toContain('data-testid="fb"');
  });
});

describe("<SaverLink>", () => {
  const link = <SaverLink href="/feed">Feed</SaverLink>;

  it("prefetches as usual when the preference is off", () => {
    expect(shell(OFF, link)).toContain('data-prefetch="undefined"');
  });

  it("does not prefetch under the data saver or before it is known", () => {
    expect(shell(ON, link)).toContain('data-prefetch="false"');
    expect(shell({ ...OFF, ready: false }, link)).toContain('data-prefetch="false"');
  });

  it("lets an explicit prefetch prop win", () => {
    expect(shell(ON, <SaverLink href="/x" prefetch>x</SaverLink>)).toContain('data-prefetch="true"');
  });
});

describe("the data-saver setting", () => {
  it("is a labelled switch with its explanation", () => {
    const html = shell(OFF, <DataSaverCard />);
    expect(html).toContain("Data saver");
    expect(html).toContain('role="switch"');
    expect(html).toContain('aria-checked="false"');
    expect(html).toMatch(/<label[^>]*for="[^"]+"[^>]*>Use data saver<\/label>/);
    expect(html).toContain("aria-describedby=");
    expect(html).not.toContain('data-testid="data-saver-browser-hint"');
  });

  it("shows it on when the preference is on", () => {
    expect(shell(ON, <DataSaverCard />)).toContain('aria-checked="true"');
  });

  it("explains a default that came from the browser, and only then", () => {
    const fromBrowser = { ...ON, choice: null, browserAsks: true };
    expect(shell(fromBrowser, <DataSaverCard />)).toContain('data-testid="data-saver-browser-hint"');
    expect(shell({ ...fromBrowser, choice: true }, <DataSaverCard />)).not.toContain('data-testid="data-saver-browser-hint"');
    expect(shell({ ...fromBrowser, choice: false, saver: false }, <DataSaverCard />)).not.toContain('data-testid="data-saver-browser-hint"');
  });

  it("is in Amharic for an Amharic screen", () => {
    const html = shell(OFF, <DataSaverCard />, "am");
    expect(html).toContain(messages.am.account.dataSaver.title);
    expect(html).toContain(messages.am.account.dataSaver.label);
  });
});

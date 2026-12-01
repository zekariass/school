import { PHONE_ONLY_NAMESPACES, catalogFor, messages, overlayMessages, withoutNamespaces } from "@school/i18n";
import { createTranslator, IntlError, IntlErrorCode } from "next-intl";
import { describe, expect, it, vi } from "vitest";
import { intlMessageFallback, reportIntlError } from "./intl-fallback";

type Tree = { [key: string]: string | Tree };

/** Amharic without the messages named by `drop` (dotted paths), as a catalog that is still being translated. */
function amharicWithout(...drop: string[]): Tree {
  const copy = JSON.parse(JSON.stringify(messages.am)) as Tree;
  for (const path of drop) {
    const parts = path.split(".");
    let node = copy;
    for (const part of parts.slice(0, -1)) node = node[part] as Tree;
    delete node[parts[parts.length - 1]!];
  }
  return copy;
}

function translator(catalog: Tree, namespace: string, locale: "am" | "en" = "am") {
  const fallback = vi.fn((info: { namespace?: string; key: string }) => intlMessageFallback({ ...info, error: new IntlError(IntlErrorCode.MISSING_MESSAGE) }, false));
  const t = createTranslator({
    locale,
    messages: catalog as never,
    namespace: namespace as never,
    getMessageFallback: fallback as never,
    onError: () => undefined,
  });
  return { t: t as unknown as (key: string, values?: Record<string, string | number>) => string, fallback };
}

describe("a message a language lacks reads in English, never as a key", () => {
  const english = messages.en as unknown as Tree;
  const at = (tree: Tree, path: string) => path.split(".").reduce((node, part) => (node as Tree)?.[part] as Tree, tree) as unknown;
  // One message in a few namespaces, at different depths, missing from the Amharic catalog.
  const dropped = ["auth.signIn", "account.title", "console.loading", "school.attendance.page.title"];
  const catalog = amharicWithout(...dropped);

  it("through the same overlay the app's request config uses (every namespace depth)", () => {
    const merged = withoutNamespaces(overlayMessages(english, catalog), PHONE_ONLY_NAMESPACES);
    for (const path of dropped) {
      const expected = at(english, path);
      expect(typeof expected, `${path} must be an English message`).toBe("string");
      expect(at(catalog, path), `${path} must be missing from the test catalog`).toBeUndefined();
      const { t, fallback } = translator(merged, path.slice(0, path.lastIndexOf(".")));
      expect(t(path.slice(path.lastIndexOf(".") + 1)), path).toBe(expected);
      expect(fallback).not.toHaveBeenCalled();
    }
  });

  it("and without the overlay the same lookup would have shown the key (the failure this prevents)", () => {
    const { t, fallback } = translator(catalog, "auth");
    expect(t("signIn")).toBe("");
    expect(fallback).toHaveBeenCalledTimes(1);
  });

  it("the shipped Amharic catalog resolves every English leaf through catalogFor", () => {
    const am = catalogFor("am") as unknown as Tree;
    const stack: [Tree, string][] = [[messages.en as unknown as Tree, ""]];
    let checked = 0;
    while (stack.length) {
      const [node, prefix] = stack.pop()!;
      for (const [key, value] of Object.entries(node)) {
        const path = prefix ? `${prefix}.${key}` : key;
        if (typeof value === "string") {
          const found = path.split(".").reduce((n, part) => (n as Tree)?.[part] as Tree, am) as unknown;
          expect(typeof found === "string" && found.length > 0, path).toBe(true);
          checked++;
        } else stack.push([value, path]);
      }
    }
    expect(checked).toBeGreaterThan(3000);
  });
});

describe("a message no catalog has", () => {
  it("shows nothing in production and the key in development", () => {
    const error = new IntlError(IntlErrorCode.MISSING_MESSAGE);
    expect(intlMessageFallback({ namespace: "school.feed", key: "nope", error }, false)).toBe("");
    expect(intlMessageFallback({ namespace: "school.feed", key: "nope", error }, true)).toBe("school.feed.nope");
    expect(intlMessageFallback({ key: "nope", error }, true)).toBe("nope");
    expect(intlMessageFallback({ key: "nope", error }, false)).toBe("");
  });

  it("is reported in development only, and other errors always", () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => undefined);
    const err = vi.spyOn(console, "error").mockImplementation(() => undefined);
    reportIntlError(new IntlError(IntlErrorCode.MISSING_MESSAGE, "missing"), false);
    expect(warn).not.toHaveBeenCalled();
    reportIntlError(new IntlError(IntlErrorCode.MISSING_MESSAGE, "missing"), true);
    expect(warn).toHaveBeenCalledTimes(1);
    reportIntlError(new IntlError(IntlErrorCode.FORMATTING_ERROR, "bad"), false);
    expect(err).toHaveBeenCalledTimes(1);
    warn.mockRestore();
    err.mockRestore();
  });

  it("an unknown key through a real translator gives the fallback text", () => {
    const { t, fallback } = translator(messages.en as unknown as Tree, "auth", "en");
    expect(t("thisKeyDoesNotExist")).toBe("");
    expect(fallback).toHaveBeenCalledTimes(1);
  });
});

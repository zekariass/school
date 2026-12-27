import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { NextIntlClientProvider } from "next-intl";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { CERTIFICATE_DESIGNS, certificateBodyHtml, medal, renderSvg, type CertificateModel } from "@school/certificates";
import { messages } from "@school/i18n";
import { buildCertificateTextTable } from "@/lib/certificates/text-table";
import { modelOf, type CertificateViewLike } from "@/lib/certificates/texts";
import { CertificateFace, expectedImages, type RenderCertificateImage } from "./certificate-face";

const table = buildCertificateTextTable();

function view(over: Partial<CertificateViewLike["template"]> = {}, rest: Partial<CertificateViewLike> = {}): CertificateViewLike {
  return {
    studentName: "Abebe Kebede",
    badge: { name: "Reading Champion", description: "Thirty reading points" },
    school: { name: "Sunrise School", logoMediaId: "logo-1", timeZone: "Africa/Addis_Ababa", calendarCode: "GREGORIAN" },
    awardedAt: "2026-12-12T21:30:00Z",
    language: "en",
    template: {
      design: "CLASSIC",
      palette: "GRAPE",
      pageSize: "A4",
      orientation: "LANDSCAPE",
      texts: { closing: "Keep reading!" },
      options: { showLogo: true, showSchoolName: true, showBadgeIcon: true, showBadgeDescription: true, showDate: true },
      backgroundMediaId: "bg-1",
      emblemMediaId: "emblem-1",
      signatures: [
        { name: "A. Teacher", title: "Principal", artMediaId: "sig-1" },
        { name: "B. Teacher", title: null, artMediaId: null },
      ],
      ...over,
    },
    ...rest,
  };
}

/** A stand-in picture with the url the HTML version gets, so both documents can be compared element by element. */
// eslint-disable-next-line @next/next/no-img-element -- a stand-in for the signed picture of <MediaImage>
const picture: RenderCertificateImage = ({ mediaId, className }) => <img className={className} src={`https://files.example/${mediaId}.jpg`} alt="" />;

const images = (m: CertificateModel) => ({
  logo: m.media.logo ? `https://files.example/${m.media.logo}.jpg` : null,
  background: m.media.background ? `https://files.example/${m.media.background}.jpg` : null,
  emblem: m.media.emblem ? `https://files.example/${m.media.emblem}.jpg` : null,
  signatures: m.media.signatures.map((id) => (id ? `https://files.example/${id}.jpg` : null)),
});

function reactHtml(model: CertificateModel) {
  return renderToStaticMarkup(<CertificateFace model={model} renderImage={picture} />);
}

/** Every opening tag with the attributes that the stylesheet and the print rules depend on. */
function skeleton(html: string): string[] {
  // React 19 adds `<link rel="preload">` hints for pictures when it renders to a string: not part of the sheet.
  return [...html.matchAll(/<(\w+)([^>]*)>/g)].filter(([, tag]) => tag !== "link").map(([, tag, attrs]) => {
    const pick = (name: string) => new RegExp(`\\s${name}="([^"]*)"`).exec(attrs ?? "")?.[1];
    return [tag, pick("class"), pick("data-design"), pick("data-orientation"), / data-background/.test(attrs ?? "") ? "bg" : "", pick("lang"), pick("dir"), pick("aria-hidden"), (pick("style") ?? "").replace(/\s/g, "")].join("|");
  });
}

describe("the certificate face draws the structure of certificateBodyHtml", () => {
  const cases: [string, CertificateViewLike][] = [
    ["a full CLASSIC certificate with art and two signatures", view()],
    ["a PLAIN design without a decoration", view({ design: "PLAIN", backgroundMediaId: undefined })],
    ["one signature, no emblem, portrait, MODERN", view({ design: "MODERN", orientation: "PORTRAIT", emblemMediaId: undefined, signatures: [{ name: "A. Teacher", title: "Head", artMediaId: "sig-1" }] })],
    ["no signatures and every option off", view({ signatures: [], options: { showLogo: false, showSchoolName: false, showBadgeIcon: false, showBadgeDescription: false, showDate: false } })],
    ["an Amharic certificate with the sentences of its language", view({ design: "STARS", palette: "CORAL" }, { language: "am", studentName: "አበበ ከበደ" })],
    ["a letter-size RIBBON", view({ design: "RIBBON", pageSize: "LETTER", palette: "SKY" })],
  ];

  it.each(cases)("%s", (_name, input) => {
    const model = modelOf(input, table);
    expect(skeleton(reactHtml(model))).toEqual(skeleton(certificateBodyHtml(model, images(model))));
  });

  it("writes the same text in the same order", () => {
    const model = modelOf(view(), table);
    const text = (html: string) => [...html.replace(/<style[\s\S]*?<\/style>/g, "").matchAll(/>([^<]+)</g)].map((m) => m[1]!.replace(/&#x27;|&#39;/g, "'"));
    expect(text(reactHtml(model))).toEqual(text(certificateBodyHtml(model, images(model))));
  });

  it("draws every decoration exactly as renderSvg does", () => {
    for (const design of CERTIFICATE_DESIGNS) {
      const model = modelOf(view({ design }), table);
      const react = reactHtml(model);
      const svg = model.decoration ? renderSvg(model.decoration) : null;
      if (svg) expect(react).toContain(svg);
      else expect(react).not.toContain("cert__decoration");
    }
  });

  it("draws the medal as renderSvg does", () => {
    const model = modelOf(view(), table);
    expect(reactHtml(model)).toContain(renderSvg(medal(model.colors)));
  });

  it("puts the language and the direction of the certificate on the sheet, not those of the screen", () => {
    const html = reactHtml(modelOf(view({}, { language: "am" }), table));
    expect(html).toContain('lang="am"');
    expect(html).toContain('dir="ltr"');
  });
});

describe("the images of a sheet", () => {
  it("lists what has to settle before printing: logo, background, emblem and the signatures that are drawn", () => {
    expect(expectedImages(modelOf(view(), table))).toEqual(["logo:logo-1", "background:bg-1", "emblem:emblem-1", "signature:sig-1"]);
    expect(expectedImages(modelOf(view({ backgroundMediaId: undefined, emblemMediaId: undefined, signatures: [] }, { school: { name: "S", timeZone: "UTC", calendarCode: "GREGORIAN" } }), table))).toEqual([]);
  });

  it("goes through MediaImage by default, which leaves no wrapper element around a picture", () => {
    const model = modelOf(view(), table);
    const client = new QueryClient();
    const html = renderToStaticMarkup(
      <NextIntlClientProvider locale="en" messages={messages.en}>
        <QueryClientProvider client={client}>
          <CertificateFace model={model} variant="SMALL" />
        </QueryClientProvider>
      </NextIntlClientProvider>,
    );
    // Before the signed links arrive a picture is its (aria-hidden) skeleton, which carries the sheet's class.
    expect(html).toContain('class="cert"');
    expect(html).toContain("Abebe Kebede");
  });
});

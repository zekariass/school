import { describe, expect, it } from 'vitest';
import {
  buildCertificate,
  certificateBodyHtml,
  certificateColors,
  certificateDocumentHtml,
  CERTIFICATE_DESIGNS,
  CERTIFICATE_PALETTES,
  cleanText,
  decoration,
  directionOf,
  escapeHtml,
  nameSizeMm,
  pageGeometry,
  renderSvg,
  safeImageSrc,
  signatureSlots,
  type CertificateInput,
  type SvgNode,
} from './index';

const defaults = { headline: 'Certificate of Achievement', presented: 'This certificate is presented to', earned: 'for earning the badge' };

function input(overrides: Partial<CertificateInput['template']> = {}, rest: Partial<CertificateInput> = {}): CertificateInput {
  return {
    studentName: 'Abebe Kebede',
    badge: { name: 'Reading Champion', description: 'Thirty reading points' },
    school: { name: 'Sunrise School', logoMediaId: 'logo-1' },
    language: 'en',
    template: {
      design: 'CLASSIC',
      palette: 'GRAPE',
      pageSize: 'A4',
      orientation: 'LANDSCAPE',
      texts: {},
      options: { showLogo: true, showSchoolName: true, showBadgeIcon: true, showBadgeDescription: false, showDate: true },
      signatures: [],
      ...overrides,
    },
    ...rest,
  };
}

function walk(node: SvgNode, visit: (n: SvgNode) => void) {
  visit(node);
  node.children?.forEach((child) => walk(child, visit));
}

describe('page geometry', () => {
  it('has the paper sizes in millimetres for both orientations', () => {
    expect(pageGeometry('A4', 'LANDSCAPE')).toMatchObject({ widthMm: 297, heightMm: 210, cssSize: 'A4 landscape' });
    expect(pageGeometry('A4', 'PORTRAIT')).toMatchObject({ widthMm: 210, heightMm: 297, cssSize: 'A4 portrait' });
    expect(pageGeometry('LETTER', 'LANDSCAPE')).toMatchObject({ widthMm: 279.4, heightMm: 215.9, cssSize: 'letter landscape' });
  });

  it('falls back to A4 landscape for unknown values (the built-in default)', () => {
    expect(pageGeometry('A0', 'SIDEWAYS')).toMatchObject({ pageSize: 'A4', orientation: 'LANDSCAPE' });
  });
});

describe('colours', () => {
  it('has fixed light colours for every palette and falls back to GRAPE', () => {
    for (const name of CERTIFICATE_PALETTES) {
      const c = certificateColors(name);
      expect(c.paper).toBe('#FFFFFF');
      expect(c.accentText).toMatch(/^#[0-9A-F]{6}$/);
    }
    expect(certificateColors('NEON')).toEqual(certificateColors('GRAPE'));
  });
});

describe('texts (C4: an empty text is the catalog sentence)', () => {
  it('uses the school text when there is one and the default otherwise', () => {
    const model = buildCertificate(input({ texts: { headline: '  Star   of the Week ', presented: '   ', closing: null } }), { defaults });
    expect(model.headline).toBe('Star of the Week');
    expect(model.presented).toBe(defaults.presented);
    expect(model.closing).toBeNull();
    expect(model.earned).toBe(defaults.earned);
  });

  it('cleans white space and treats blank text as missing', () => {
    expect(cleanText(' a \n b ')).toBe('a b');
    expect(cleanText('\t')).toBeNull();
    expect(cleanText(undefined)).toBeNull();
  });
});

describe('options (C6)', () => {
  it('hides what the template switches off', () => {
    const model = buildCertificate(
      input({ options: { showLogo: false, showSchoolName: false, showBadgeIcon: false, showBadgeDescription: false, showDate: false } }),
      { defaults, dateLine: 'Awarded on 1 May 2026' },
    );
    expect(model.media.logo).toBeNull();
    expect(model.schoolName).toBeNull();
    expect(model.description).toBeNull();
    expect(model.dateLine).toBeNull();
    expect(certificateBodyHtml(model)).not.toContain('cert__medal');
  });

  it('shows the description and the date when switched on', () => {
    const model = buildCertificate(input({ options: { showLogo: true, showSchoolName: true, showBadgeIcon: true, showBadgeDescription: true, showDate: true } }), {
      defaults,
      dateLine: 'Awarded on 1 May 2026',
    });
    expect(model.description).toBe('Thirty reading points');
    expect(model.dateLine).toBe('Awarded on 1 May 2026');
    expect(model.media.logo).toBe('logo-1');
  });

  it('has no logo when the school has none', () => {
    const model = buildCertificate(input({}, { school: { name: 'S', logoMediaId: null } }), { defaults });
    expect(model.media.logo).toBeNull();
  });
});

describe('the name fits one line', () => {
  it('keeps short names large and shrinks long ones, never below 6 mm', () => {
    const page = pageGeometry('A4', 'LANDSCAPE');
    expect(nameSizeMm('Abebe', 'CLASSIC', page)).toBe(16);
    const long = nameSizeMm('Wolde-Giorgis Haile-Mariam Tesfaye Gebre-Selassie', 'CLASSIC', page);
    expect(long).toBeLessThan(16);
    expect(long).toBeGreaterThanOrEqual(6);
    expect(nameSizeMm('x'.repeat(400), 'CLASSIC', page)).toBe(6);
  });

  it('is smaller on a portrait page and beside the MODERN band', () => {
    const name = 'Mekdes Alemayehu Tadesse Bekele';
    const landscape = pageGeometry('A4', 'LANDSCAPE');
    expect(nameSizeMm(name, 'CLASSIC', pageGeometry('A4', 'PORTRAIT'))).toBeLessThan(nameSizeMm(name, 'CLASSIC', landscape));
    expect(nameSizeMm(name, 'MODERN', landscape)).toBeLessThanOrEqual(nameSizeMm(name, 'CLASSIC', landscape));
  });
});

describe('signatures', () => {
  it('puts one block on the right and two on both sides, at most two', () => {
    const one = buildCertificate(input({ signatures: [{ name: 'Ms Hana', title: 'Principal' }] }), { defaults });
    expect(signatureSlots(one)).toEqual([null, 0]);
    const three = buildCertificate(input({ signatures: [{ name: 'A' }, { name: 'B', artMediaId: 'sig-b' }, { name: 'C' }] }), { defaults });
    expect(three.signatures).toHaveLength(2);
    expect(three.media.signatures).toEqual([null, 'sig-b']);
    expect(signatureSlots(three)).toEqual([0, 1]);
  });
});

describe('designs', () => {
  it('draws every design but PLAIN, in both orientations, within the page', () => {
    for (const design of CERTIFICATE_DESIGNS) {
      for (const orientation of ['LANDSCAPE', 'PORTRAIT']) {
        const page = pageGeometry('A4', orientation);
        const svg = decoration(design, certificateColors('SKY'), page);
        if (design === 'PLAIN') {
          expect(svg).toBeNull();
          continue;
        }
        expect(svg?.tag).toBe('svg');
        expect(svg?.attrs.viewBox).toBe(`0 0 ${page.widthMm} ${page.heightMm}`);
        expect(svg?.attrs['aria-hidden']).toBe('true');
        walk(svg!, (n) => {
          for (const value of Object.values(n.attrs)) {
            expect(String(value)).not.toMatch(/NaN|undefined|url\(|javascript/i);
          }
        });
      }
    }
  });

  it('falls back to CLASSIC for an unknown design', () => {
    const model = buildCertificate(input({ design: 'BAROQUE' }), { defaults });
    expect(model.design).toBe('CLASSIC');
    expect(model.decoration).not.toBeNull();
  });
});

describe('markup is escaped (C7)', () => {
  const hostile = '<img src=x onerror=alert(1)>"\'&';

  it('escapes every text that a school or a person wrote', () => {
    const model = buildCertificate(
      input(
        { texts: { headline: hostile, presented: hostile, closing: hostile }, signatures: [{ name: hostile, title: hostile }] },
        { studentName: hostile, badge: { name: hostile, description: hostile }, school: { name: hostile } },
      ),
      { defaults, dateLine: hostile },
    );
    const html = certificateBodyHtml(model);
    expect(html).not.toContain('<img src=x');
    expect(html).not.toContain('onerror=alert(1)>');
    expect(html).toContain('&lt;img src=x onerror=alert(1)&gt;&quot;&#39;&amp;');
  });

  it('escapes the five characters', () => {
    expect(escapeHtml(`<a href="x">'&'</a>`)).toBe('&lt;a href=&quot;x&quot;&gt;&#39;&amp;&#39;&lt;/a&gt;');
  });

  it('writes only known SVG elements and no event or link attributes', () => {
    const svg = renderSvg({
      tag: 'g',
      attrs: { onload: 'alert(1)', href: 'javascript:x', fill: '"><script>' },
      children: [{ tag: 'script' as never, attrs: {} }],
    });
    expect(svg).toBe('<g fill="&quot;&gt;&lt;script&gt;"></g>');
  });

  it('loads images only from https, file or inline JPEG, PNG and WebP', () => {
    expect(safeImageSrc('https://media.example/a.jpg?sig=1')).toBe('https://media.example/a.jpg?sig=1');
    expect(safeImageSrc('file:///cache/a.jpg')).toBe('file:///cache/a.jpg');
    expect(safeImageSrc('data:image/png;base64,iVBORw0KGgo=')).toBe('data:image/png;base64,iVBORw0KGgo=');
    expect(safeImageSrc('javascript:alert(1)')).toBeNull();
    expect(safeImageSrc('http://media.example/a.jpg')).toBeNull();
    expect(safeImageSrc('data:image/svg+xml;base64,PHN2Zz4=')).toBeNull();
    expect(safeImageSrc('not a url')).toBeNull();
    expect(safeImageSrc(null)).toBeNull();
  });

  it('drops an unsafe image instead of writing it', () => {
    const model = buildCertificate(input(), { defaults });
    const html = certificateBodyHtml(model, { logo: 'javascript:alert(1)', background: 'data:text/html,x' });
    expect(html).not.toContain('javascript:');
    expect(html).not.toContain('cert__background');
    expect(html).not.toContain('data-background');
  });
});

describe('structure', () => {
  it('has the documented elements in order, with art and the background flag', () => {
    const model = buildCertificate(input({ signatures: [{ name: 'A', title: 'Teacher' }, { name: 'B' }], backgroundMediaId: 'bg', emblemMediaId: 'em' }), {
      defaults,
      dateLine: 'Awarded on 1 May 2026',
    });
    const html = certificateBodyHtml(model, {
      logo: 'https://m/logo',
      background: 'https://m/bg',
      emblem: 'https://m/em',
      signatures: ['https://m/sig-a', null],
    });
    const classes = [...html.matchAll(/class="([a-z_-]+)"/g)].map((m) => m[1]);
    expect(classes).toEqual([
      'cert', 'cert__background', 'cert__decoration', 'cert__content', 'cert__header', 'cert__logo', 'cert__school', 'cert__main',
      'cert__headline', 'cert__presented', 'cert__name', 'cert__earned', 'cert__badge', 'cert__medal', 'cert__footer', 'cert__signature',
      'cert__signature-art', 'cert__signature-name', 'cert__signature-title', 'cert__seal', 'cert__emblem', 'cert__date', 'cert__signature',
      'cert__signature-name',
    ]);
    expect(html).toContain('data-background=""');
    expect(html).toContain('data-design="CLASSIC"');
    expect(html).toContain('--cert-w:297mm');
  });

  it('follows the language for direction', () => {
    expect(directionOf('ar')).toBe('rtl');
    expect(directionOf('en-GB')).toBe('ltr');
    const model = buildCertificate(input({}, { language: 'he' }), { defaults });
    expect(certificateBodyHtml(model)).toContain('dir="rtl"');
  });
});

describe('printable document', () => {
  it('prints one certificate per sheet with the page size and a fixed title', () => {
    const model = buildCertificate(input({ orientation: 'PORTRAIT', pageSize: 'LETTER' }), { defaults });
    const html = certificateDocumentHtml([{ model }, { model }], { title: 'Certificate' });
    expect(html.startsWith('<!doctype html>')).toBe(true);
    expect(html).toContain('@page{size:letter portrait;margin:0}');
    // a certificate is 1 mm shorter than the sheet in print, or iOS adds a blank sheet after each one
    expect(html).toContain('html .cert{height:calc(var(--cert-h) - 1mm)');
    expect(html.indexOf('html .cert{height')).toBeGreaterThan(html.indexOf('.cert{position:relative'));
    expect(html).toContain('<title>Certificate</title>');
    expect(html.match(/<article class="cert"/g)).toHaveLength(2);
    expect(html).not.toContain('<script');
  });

  it('writes every distinct image once and lets each certificate refer to it', () => {
    const model = buildCertificate(input({ backgroundMediaId: 'bg', signatures: [{ name: 'A', artMediaId: 's' }] }), { defaults });
    const background = 'data:image/jpeg;base64,/9j/4AAQ';
    const images = { logo: 'https://media.example/logo?sig=1', background, signatures: ['https://media.example/sig?sig=2'] };
    const html = certificateDocumentHtml(Array.from({ length: 30 }, () => ({ model, images })), { title: 'Certificate' });
    expect(html.split(background)).toHaveLength(2);
    expect(html.match(/content:url\(/g)).toHaveLength(3);
    expect(html.match(/<img class="cert__background" data-img="i\d+" alt="">/g)).toHaveLength(30);
    expect(html).not.toMatch(/<img [^>]*src=/);
  });

  it('cannot break out of the stylesheet through an image address', () => {
    const model = buildCertificate(input(), { defaults });
    const html = certificateDocumentHtml([{ model, images: { logo: 'https://x.example/a"b\'</style><script>alert(1)</script>' } }], { title: 'T' });
    expect(html).not.toContain('<script>');
    expect(html.match(/<\/style>/g)).toHaveLength(1);
    const rule = html.match(/content:url\("([^"]*)"\)/);
    expect(rule?.[1]).not.toMatch(/["'<>\\]/);
  });

  it('removes white space from inline images', () => {
    expect(safeImageSrc('data:image/png;base64,iVBO\nRw0K Ggo=')).toBe('data:image/png;base64,iVBORw0KGgo=');
  });
});

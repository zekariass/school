import { describe, expect, it } from 'vitest';

import { imageDataUri, sniffImage, toBase64 } from './data-uri';

const bytes = (text: string) => new Uint8Array([...text].map((char) => char.charCodeAt(0)));

describe('toBase64', () => {
  it('matches the standard encoding, with padding', () => {
    expect(toBase64(bytes(''))).toBe('');
    expect(toBase64(bytes('f'))).toBe('Zg==');
    expect(toBase64(bytes('fo'))).toBe('Zm8=');
    expect(toBase64(bytes('foo'))).toBe('Zm9v');
    expect(toBase64(bytes('foobar'))).toBe('Zm9vYmFy');
  });
  it('encodes every byte value and a long input like Buffer does', () => {
    const all = Uint8Array.from({ length: 256 }, (_, i) => i);
    expect(toBase64(all)).toBe(Buffer.from(all).toString('base64'));
    const long = Uint8Array.from({ length: 3 * 4096 * 2 + 5 }, (_, i) => (i * 31) % 256);
    expect(toBase64(long)).toBe(Buffer.from(long).toString('base64'));
  });
});

describe('sniffImage', () => {
  it('knows JPEG, PNG and WebP by their first bytes', () => {
    expect(sniffImage(new Uint8Array([0xff, 0xd8, 0xff, 0xe0]))).toBe('image/jpeg');
    expect(sniffImage(new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0]))).toBe('image/png');
    expect(sniffImage(bytes('RIFF....WEBPVP8 '))).toBe('image/webp');
  });
  it('refuses everything else: an SVG, an HTML error page, an empty answer', () => {
    expect(sniffImage(bytes('<svg xmlns="http://www.w3.org/2000/svg"></svg>'))).toBeNull();
    expect(sniffImage(bytes('<!doctype html><title>denied</title>'))).toBeNull();
    expect(sniffImage(new Uint8Array())).toBeNull();
  });
});

describe('imageDataUri', () => {
  it('is an inline image the print engine can read, and nothing for a non-image', () => {
    expect(imageDataUri(new Uint8Array([0xff, 0xd8, 0xff, 0xe0]))).toBe('data:image/jpeg;base64,/9j/4A==');
    expect(imageDataUri(bytes('<svg/>'))).toBeNull();
  });
});

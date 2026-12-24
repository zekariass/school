import { describe, expect, it } from 'vitest';

import { printCertificates, sharePdf, type PrintDeps, type PrintJob } from './share';

const JOB: PrintJob = { html: '<html></html>', width: 842, height: 595, landscape: true };

function deps(options: { available?: boolean; printFails?: boolean; shareFails?: boolean; pdfFails?: boolean } = {}) {
  const calls: string[] = [];
  const value: PrintDeps = {
    printHtml: async () => {
      calls.push('print');
      if (options.printFails) throw new Error('closed');
    },
    toPdf: async () => {
      calls.push('pdf');
      if (options.pdfFails) throw new Error('render');
      return 'file:///cache/Print/x.pdf';
    },
    available: async () => {
      calls.push('available');
      return options.available ?? true;
    },
    share: async (uri) => {
      calls.push(`share ${uri}`);
      if (options.shareFails) throw new Error('cancelled');
    },
    dispose: (uri) => {
      calls.push(`dispose ${uri}`);
    },
  };
  return { value, calls };
}

describe('printCertificates', () => {
  it('opens the print dialog', async () => {
    const { value, calls } = deps();
    expect(await printCertificates(JOB, value)).toBe('dialog-closed');
    expect(calls).toEqual(['print']);
  });
  it('is not an error when the person closes the dialog without printing', async () => {
    const { value } = deps({ printFails: true });
    await expect(printCertificates(JOB, value)).resolves.toBe('dialog-closed');
  });
});

describe('sharePdf', () => {
  it('asks whether sharing exists first, makes the PDF, shares it, then deletes it', async () => {
    const { value, calls } = deps();
    expect(await sharePdf(JOB, value)).toBe('shared');
    expect(calls).toEqual(['available', 'pdf', 'share file:///cache/Print/x.pdf', 'dispose file:///cache/Print/x.pdf']);
  });

  it('renders nothing on a phone that cannot share', async () => {
    const { value, calls } = deps({ available: false });
    expect(await sharePdf(JOB, value)).toBe('unavailable');
    expect(calls).toEqual(['available']);
  });

  it('deletes the PDF even when the share fails', async () => {
    const { value, calls } = deps({ shareFails: true });
    await expect(sharePdf(JOB, value)).rejects.toThrow('cancelled');
    expect(calls.at(-1)).toBe('dispose file:///cache/Print/x.pdf');
  });

  it('has nothing to delete when the PDF could not be made, and says so', async () => {
    const { value, calls } = deps({ pdfFails: true });
    await expect(sharePdf(JOB, value)).rejects.toThrow('render');
    expect(calls.some((call) => call.startsWith('dispose'))).toBe(false);
  });
});

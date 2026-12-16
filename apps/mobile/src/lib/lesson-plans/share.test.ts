import { describe, expect, it } from 'vitest';

import { planFileName, sharePlanPdf, type PlanShareDeps } from './share';

function deps(over: Partial<PlanShareDeps> = {}, log: string[] = []): PlanShareDeps {
  return {
    available: async () => {
      log.push('available');
      return true;
    },
    fetchPdf: async (schoolId, planId, language) => {
      log.push(`fetch ${schoolId} ${planId} ${language}`);
      return new ArrayBuffer(4);
    },
    save: async (_bytes, fileName) => {
      log.push(`save ${fileName}`);
      return `file:///cache/${fileName}`;
    },
    share: async (uri) => {
      log.push(`share ${uri}`);
    },
    dispose: (uri) => {
      log.push(`dispose ${uri}`);
    },
    ...over,
  };
}

describe('the file name of a shared plan', () => {
  it('is made of the plan id only', () => {
    expect(planFileName('0b9c5d1e-7f3a')).toBe('lesson-plan-0b9c5d1e-7f3a.pdf');
    expect(planFileName('../Fractions 5A')).toBe('lesson-plan-Fractions5A.pdf');
    expect(planFileName('')).toBe('lesson-plan.pdf');
  });
});

describe('sharing the PDF of a plan', () => {
  it('asks the device first, then the API, saves, shares and removes the file, in that order', async () => {
    const log: string[] = [];
    await expect(sharePlanPdf('sch', 'plan-1', 'am', deps({}, log))).resolves.toBe('shared');
    expect(log).toEqual(['available', 'fetch sch plan-1 am', 'save lesson-plan-plan-1.pdf', 'share file:///cache/lesson-plan-plan-1.pdf', 'dispose file:///cache/lesson-plan-plan-1.pdf']);
  });
  it('costs no download (and no audited print) on a device that cannot share', async () => {
    const log: string[] = [];
    await expect(sharePlanPdf('sch', 'p', 'en', deps({ available: async () => false }, log))).resolves.toBe('unavailable');
    expect(log).toEqual([]);
  });
  it('removes the file when the share fails, and passes the failure on', async () => {
    const log: string[] = [];
    const failing = deps(
      {
        share: async () => {
          throw new Error('closed');
        },
      },
      log,
    );
    await expect(sharePlanPdf('sch', 'p', 'en', failing)).rejects.toThrow('closed');
    expect(log.at(-1)).toBe('dispose file:///cache/lesson-plan-p.pdf');
  });
  it('saves nothing when the API refuses', async () => {
    const log: string[] = [];
    const refused = deps(
      {
        fetchPdf: async () => {
          throw new Error('404');
        },
      },
      log,
    );
    await expect(sharePlanPdf('sch', 'p', 'en', refused)).rejects.toThrow('404');
    expect(log).toEqual(['available']);
  });
});

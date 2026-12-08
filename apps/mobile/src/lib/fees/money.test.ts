import { describe, expect, it } from 'vitest';

import { currencyDigits, currencyUnits, formatMoney, minorToDecimalText } from './money';

describe('minorToDecimalText', () => {
  it('writes the API number with the currency decimals, cut from the digits', () => {
    expect(minorToDecimalText(125050, 'USD')).toBe('1250.50');
    expect(minorToDecimalText(5, 'USD')).toBe('0.05');
    expect(minorToDecimalText(0, 'USD')).toBe('0.00');
    expect(minorToDecimalText(9_007_199_254_740_991, 'USD')).toBe('90071992547409.91');
  });
  it('follows the currency: none for a currency without minor units, three for a three-digit one', () => {
    expect(currencyDigits('JPY')).toBe(0);
    expect(minorToDecimalText(1500, 'JPY')).toBe('1500');
    expect(currencyDigits('KWD')).toBe(3);
    expect(minorToDecimalText(1500, 'KWD')).toBe('1.500');
  });
  it('keeps the sign', () => {
    expect(minorToDecimalText(-1250, 'USD')).toBe('-12.50');
  });
  it('falls back to two decimals for a code the runtime does not know', () => {
    expect(currencyDigits('ZZZ9')).toBe(2);
  });
});

describe('the platform’s minor units', () => {
  const countries = [
    { currency: { code: 'USD', minorUnits: 2 } },
    { currency: { code: 'JPY', minorUnits: 2 } },
    { currency: { code: 'ZZZ', minorUnits: 3 } },
    { currency: { code: 'BAD', minorUnits: -1 } },
  ];
  it('are taken from the enabled countries, ignoring a figure that cannot be one', () => {
    expect(currencyUnits(countries)).toEqual({ USD: 2, JPY: 2, ZZZ: 3 });
    expect(currencyUnits(undefined)).toEqual({});
  });
  it('win over the runtime when the code matches, and the runtime answers for a code the platform does not list', () => {
    const units = currencyUnits(countries);
    expect(currencyDigits('JPY', units)).toBe(2);
    expect(minorToDecimalText(1500, 'JPY', units)).toBe('15.00');
    expect(minorToDecimalText(1500, 'ZZZ', units)).toBe('1.500');
    expect(currencyDigits('KWD', units)).toBe(3);
    expect(formatMoney(1500, 'JPY', 'en', units)).toContain('15.00');
  });
});

describe('formatMoney', () => {
  it('shows exactly the amount with the currency and its decimals', () => {
    const text = formatMoney(125050, 'USD', 'en');
    expect(text).toContain('1,250.50');
  });
  it('shows the code and the plain amount when the runtime cannot format', () => {
    expect(formatMoney(125050, 'not-a-currency', 'en')).toBe('1250.50 not-a-currency');
  });
  it('never invents a different amount for a whole-unit amount', () => {
    expect(formatMoney(100000, 'USD', 'en')).toContain('1,000.00');
  });
});

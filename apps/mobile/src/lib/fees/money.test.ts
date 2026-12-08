import { describe, expect, it } from 'vitest';

import { currencyDigits, formatMoney, minorToDecimalText } from './money';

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

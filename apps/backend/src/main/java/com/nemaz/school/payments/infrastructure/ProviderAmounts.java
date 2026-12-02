package com.nemaz.school.payments.infrastructure;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.regex.Pattern;

import com.nemaz.school.payments.domain.ProviderUnavailableException;
import com.nemaz.school.reference.ReferenceData;
import tools.jackson.databind.JsonNode;

/**
 * Amounts between the core's minor units and a provider's major units (M22b), exactly: the number of minor digits of a
 * currency comes from {@code currencies.minor_units} (D42: data, never a literal), and a provider amount that is not an exact
 * number of minor units (a third decimal, a fraction, an exponent too large, a negative or non-numeric value) is not converted
 * at all, so the core sees no amount and {@code PaymentMatch} refuses success. Never rounds.
 */
public final class ProviderAmounts {

	private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

	private static final Pattern DECIMAL = Pattern.compile("^\\d{1,15}(\\.\\d{1,6})?$");

	private final ReferenceData reference;

	public ProviderAmounts(ReferenceData reference) {
		this.reference = reference;
	}

	/** The minor digits of a currency; {@link ProviderUnavailableException} when the currency is unknown (a configuration error). */
	public int minorUnits(String currencyCode) {
		OptionalInt digits = (currencyCode != null && CURRENCY.matcher(currencyCode).matches())
				? this.reference.currencyMinorUnits(currencyCode) : OptionalInt.empty();
		if (digits.isEmpty()) {
			throw new ProviderUnavailableException("currency_unknown");
		}
		return digits.getAsInt();
	}

	/** {@code 12345} minor units with two digits is {@code "123.45"}; with zero digits {@code "12345"}. */
	public String toMajor(long amountMinor, String currencyCode) {
		return BigDecimal.valueOf(amountMinor).movePointLeft(minorUnits(currencyCode)).toPlainString();
	}

	/**
	 * A provider amount (a JSON number or a decimal string, in major units) in minor units; {@code null} when it is missing or
	 * not exactly representable (never rounded) or the currency is unknown.
	 */
	public Long toMinor(JsonNode amount, String currencyCode) {
		if (amount == null || amount.isNull() || currencyCode == null) {
			return null;
		}
		String text;
		if (amount.isNumber()) {
			text = amount.decimalValue().toPlainString();
		}
		else if (amount.isString()) {
			text = amount.asString().trim();
		}
		else {
			return null;
		}
		if (!DECIMAL.matcher(text).matches()) {
			return null;
		}
		OptionalInt digits = CURRENCY.matcher(currencyCode.toUpperCase(Locale.ROOT)).matches()
				? this.reference.currencyMinorUnits(currencyCode.toUpperCase(Locale.ROOT)) : OptionalInt.empty();
		if (digits.isEmpty()) {
			return null;
		}
		BigDecimal minor = new BigDecimal(text).movePointRight(digits.getAsInt());
		try {
			BigInteger exact = minor.toBigIntegerExact();
			return (exact.bitLength() < 63) ? exact.longValue() : null;
		}
		catch (ArithmeticException ex) {
			return null;
		}
	}

}

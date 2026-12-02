package com.nemaz.school.payments;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What a payer owes for one payable right now, as the module that owns it says ({@link PayableSource}). The payment core takes
 * the amount and the currency from here only: never from a client or a provider.
 *
 * @param type the payable type, upper case ({@code SCHOOL_INVOICE}, {@code PLATFORM_INVOICE}, ...)
 * @param id the payable's id in its owner's table
 * @param schoolId the school the money goes to; {@code null} for a charge of the platform itself (a listing, a school plan)
 * @param countryCode the country whose providers apply (ISO 3166-1 alpha-2; the school's, else the payer's)
 * @param amountMinor what is due, in minor units, greater than zero
 * @param currencyCode ISO 4217
 */
public record Payable(String type, UUID id, UUID schoolId, String countryCode, long amountMinor, String currencyCode) {

	/** Payable types are upper-case codes (also the database CHECK of {@code payments.payable_type}). */
	public static final Pattern TYPE = Pattern.compile("^[A-Z][A-Z0-9_]{1,39}$");

	public Payable {
		if (type == null || !TYPE.matcher(type).matches()) {
			throw new IllegalArgumentException("Payable type must be an upper-case code");
		}
		if (id == null) {
			throw new IllegalArgumentException("Payable id is required");
		}
		if (countryCode == null || !countryCode.matches("^[A-Z]{2}$")) {
			throw new IllegalArgumentException("Country must be an ISO 3166-1 alpha-2 code");
		}
		if (amountMinor <= 0) {
			throw new IllegalArgumentException("A payable amount must be greater than zero");
		}
		if (currencyCode == null || !currencyCode.matches("^[A-Z]{3}$")) {
			throw new IllegalArgumentException("Currency must be an ISO 4217 code");
		}
	}

}

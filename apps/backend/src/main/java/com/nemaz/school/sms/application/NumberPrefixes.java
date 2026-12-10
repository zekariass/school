package com.nemaz.school.sms.application;

import java.util.Optional;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber;

/** The prefix a number's rate is counted under: the country calling code and the first three digits of the national number. */
final class NumberPrefixes {

	private static final PhoneNumberUtil UTIL = PhoneNumberUtil.getInstance();

	private NumberPrefixes() {
	}

	/**
	 * True when the number is a mobile number (or a range that may be mobile or fixed): the only numbers a text is sent to. Premium
	 * rate, shared cost, toll free, VoIP, personal-number, pager, UAN and fixed-line ranges of an enabled country are refused.
	 */
	static boolean textable(String phoneE164) {
		if (phoneE164 == null || phoneE164.length() > 32) {
			return false;
		}
		try {
			PhoneNumberUtil.PhoneNumberType type = UTIL.getNumberType(UTIL.parse(phoneE164, null));
			return type == PhoneNumberUtil.PhoneNumberType.MOBILE || type == PhoneNumberUtil.PhoneNumberType.FIXED_LINE_OR_MOBILE;
		}
		catch (NumberParseException ex) {
			return false;
		}
	}

	/** {@code +2519} followed by two more digits for a number of that range; empty when {@code phoneE164} is not a number. */
	static Optional<String> of(String phoneE164) {
		if (phoneE164 == null || phoneE164.length() > 32) {
			return Optional.empty();
		}
		try {
			PhoneNumber number = UTIL.parse(phoneE164, null);
			String national = UTIL.getNationalSignificantNumber(number);
			String head = (national.length() > 3) ? national.substring(0, 3) : national;
			return Optional.of("+" + number.getCountryCode() + head);
		}
		catch (NumberParseException ex) {
			return Optional.empty();
		}
	}

}

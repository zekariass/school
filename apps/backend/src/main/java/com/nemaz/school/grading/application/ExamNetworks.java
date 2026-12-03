package com.nemaz.school.grading.application;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.web.ClientAddresses;

/**
 * The school-network allowlist of a sitting (M42), pure and without any name lookup: an entry is an address or a CIDR range, IPv4
 * with a prefix of 8 to 32 or IPv6 of 16 to 128, with no bits set beyond the prefix. Anything else is 400
 * {@code exam.network_invalid}.
 */
final class ExamNetworks {

	private ExamNetworks() {
	}

	static List<String> normalize(List<String> raw) {
		if (raw == null || raw.isEmpty()) {
			return List.of();
		}
		Set<String> out = new LinkedHashSet<>();
		for (String entry : raw) {
			out.add(one(entry));
		}
		return new ArrayList<>(out);
	}

	private static String one(String entry) {
		String text = entry.strip();
		int slash = text.indexOf('/');
		String addressText = (slash < 0) ? text : text.substring(0, slash);
		String address = ClientAddresses.normalize(addressText.toLowerCase(java.util.Locale.ROOT));
		// an IPv4-mapped IPv6 address would change family under a prefix meant for IPv6
		if (address == null || (addressText.indexOf(':') >= 0) != (address.indexOf(':') >= 0)) {
			throw invalid();
		}
		boolean v6 = address.indexOf(':') >= 0;
		int bits = v6 ? 128 : 32;
		int prefix = bits;
		if (slash >= 0) {
			String number = text.substring(slash + 1);
			if (!number.matches("[0-9]{1,3}")) {
				throw invalid();
			}
			prefix = Integer.parseInt(number);
		}
		if (prefix > bits || prefix < (v6 ? 16 : 8)) {
			throw invalid();
		}
		byte[] bytes = bytes(address);
		for (int bit = prefix; bit < bits; bit++) {
			if ((bytes[bit / 8] & (0x80 >> (bit % 8))) != 0) {
				throw invalid();
			}
		}
		return address + "/" + prefix;
	}

	private static byte[] bytes(String literal) {
		try {
			return InetAddress.getByAddress(InetAddress.ofLiteral(literal).getAddress()).getAddress();
		}
		catch (IllegalArgumentException | UnknownHostException ex) {
			throw invalid();
		}
	}

	private static ApiException invalid() {
		return ApiException.badRequest("exam.network_invalid");
	}

}

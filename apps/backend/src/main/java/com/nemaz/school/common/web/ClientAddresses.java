package com.nemaz.school.common.web;

import java.util.ArrayList;
import java.util.List;

/**
 * Parsing and normalising of one IPv4 or IPv6 <em>literal</em>, without any name lookup (nothing here ever resolves a host
 * name, so a hostile value cannot make the server contact anyone). {@link #normalize} returns the canonical text, or
 * {@code null} when the value is not exactly one address:
 * <ul>
 * <li>IPv4: four decimal octets, no leading zeros ({@code 010.0.0.1} is ambiguous), no ports, no masks.</li>
 * <li>IPv6: RFC 5952 form (lower case, no leading zeros, the longest run of zero groups as {@code ::}); an embedded IPv4 tail
 * is accepted; no zone ({@code %eth0}), no brackets, no ports. An IPv4-mapped address ({@code ::ffff:a.b.c.d}) is returned as
 * its IPv4 form, so one client is one rate-limit key whichever way the proxy wrote the address.</li>
 * </ul>
 * Lists, spaces and anything else are refused.
 */
public final class ClientAddresses {

	private static final int MAX_LENGTH = 45;

	private ClientAddresses() {
	}

	/** The canonical text of the single address {@code value}, or null when it is not a valid IPv4/IPv6 literal. */
	public static String normalize(String value) {
		if (value == null || value.isEmpty() || value.length() > MAX_LENGTH) {
			return null;
		}
		if (value.indexOf(':') >= 0) {
			return normalizeV6(value);
		}
		int[] octets = parseV4(value);
		return (octets != null) ? v4Text(octets) : null;
	}

	private static String v4Text(int[] octets) {
		return octets[0] + "." + octets[1] + "." + octets[2] + "." + octets[3];
	}

	/** Four octets, or null. */
	private static int[] parseV4(String text) {
		String[] parts = text.split("\\.", -1);
		if (parts.length != 4) {
			return null;
		}
		int[] octets = new int[4];
		for (int i = 0; i < 4; i++) {
			String part = parts[i];
			if (part.isEmpty() || part.length() > 3 || (part.length() > 1 && part.charAt(0) == '0')) {
				return null;
			}
			int number = 0;
			for (int c = 0; c < part.length(); c++) {
				char ch = part.charAt(c);
				if (ch < '0' || ch > '9') {
					return null;
				}
				number = number * 10 + (ch - '0');
			}
			if (number > 255) {
				return null;
			}
			octets[i] = number;
		}
		return octets;
	}

	private static String normalizeV6(String text) {
		int doubleColon = text.indexOf("::");
		if (doubleColon >= 0 && text.indexOf("::", doubleColon + 1) >= 0) {
			return null; // ":::" or a second "::"
		}
		String head = (doubleColon >= 0) ? text.substring(0, doubleColon) : text;
		String tail = (doubleColon >= 0) ? text.substring(doubleColon + 2) : "";
		List<Integer> first = groups(head, doubleColon < 0);
		List<Integer> second = (doubleColon >= 0) ? groups(tail, true) : List.of();
		if (first == null || second == null) {
			return null;
		}
		int total = first.size() + second.size();
		int[] hextets = new int[8];
		if (doubleColon >= 0) {
			if (total > 7) {
				return null; // "::" stands for at least one group
			}
			for (int i = 0; i < first.size(); i++) {
				hextets[i] = first.get(i);
			}
			for (int i = 0; i < second.size(); i++) {
				hextets[8 - second.size() + i] = second.get(i);
			}
		}
		else {
			if (total != 8) {
				return null;
			}
			for (int i = 0; i < 8; i++) {
				hextets[i] = first.get(i);
			}
		}
		// IPv4-mapped (::ffff:a.b.c.d): the IPv4 address
		boolean mapped = hextets[0] == 0 && hextets[1] == 0 && hextets[2] == 0 && hextets[3] == 0 && hextets[4] == 0
				&& hextets[5] == 0xffff;
		if (mapped) {
			return (hextets[6] >> 8) + "." + (hextets[6] & 0xff) + "." + (hextets[7] >> 8) + "." + (hextets[7] & 0xff);
		}
		return compress(hextets);
	}

	/**
	 * The 16-bit groups of one side of the address; an IPv4 tail ("1.2.3.4") counts as two groups and is allowed only on the last
	 * side ({@code lastSide}). Null when anything is malformed. An empty text has no groups.
	 */
	private static List<Integer> groups(String text, boolean lastSide) {
		List<Integer> out = new ArrayList<>();
		if (text.isEmpty()) {
			return out;
		}
		String[] parts = text.split(":", -1);
		for (int i = 0; i < parts.length; i++) {
			String part = parts[i];
			boolean last = i == parts.length - 1;
			if (part.indexOf('.') >= 0) {
				int[] octets = (last && lastSide) ? parseV4(part) : null;
				if (octets == null) {
					return null;
				}
				out.add((octets[0] << 8) | octets[1]);
				out.add((octets[2] << 8) | octets[3]);
				continue;
			}
			if (part.isEmpty() || part.length() > 4) {
				return null;
			}
			int number = 0;
			for (int c = 0; c < part.length(); c++) {
				char ch = part.charAt(c);
				int digit = (ch >= '0' && ch <= '9') ? ch - '0' : (ch >= 'a' && ch <= 'f') ? ch - 'a' + 10
						: (ch >= 'A' && ch <= 'F') ? ch - 'A' + 10 : -1;
				if (digit < 0) {
					return null; // ASCII hexadecimal digits only
				}
				number = number * 16 + digit;
			}
			out.add(number);
		}
		return out;
	}

	/** RFC 5952: lower case, no leading zeros, the longest run (at least two) of zero groups as "::". */
	private static String compress(int[] hextets) {
		int bestStart = -1;
		int bestLength = 0;
		for (int i = 0; i < 8;) {
			if (hextets[i] != 0) {
				i++;
				continue;
			}
			int j = i;
			while (j < 8 && hextets[j] == 0) {
				j++;
			}
			if (j - i > bestLength) {
				bestStart = i;
				bestLength = j - i;
			}
			i = j;
		}
		if (bestLength < 2) {
			bestStart = -1;
		}
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < 8; i++) {
			if (i == bestStart) {
				out.append("::");
				i += bestLength - 1;
				continue;
			}
			if (!out.isEmpty() && out.charAt(out.length() - 1) != ':') {
				out.append(':');
			}
			out.append(Integer.toHexString(hextets[i]));
		}
		return out.toString();
	}

}

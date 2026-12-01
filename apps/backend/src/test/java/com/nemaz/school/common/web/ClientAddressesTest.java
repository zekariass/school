package com.nemaz.school.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** One IPv4 or IPv6 literal, normalised, or nothing: the only shape of client address the API ever accepts from the web server. */
class ClientAddressesTest {

	@Test
	void ipv4IsKeptAsIs() {
		assertThat(ClientAddresses.normalize("203.0.113.7")).isEqualTo("203.0.113.7");
		assertThat(ClientAddresses.normalize("0.0.0.0")).isEqualTo("0.0.0.0");
		assertThat(ClientAddresses.normalize("255.255.255.255")).isEqualTo("255.255.255.255");
	}

	@Test
	void ipv6IsWrittenInTheCanonicalForm() {
		assertThat(ClientAddresses.normalize("2001:db8::1")).isEqualTo("2001:db8::1");
		assertThat(ClientAddresses.normalize("2001:0DB8:0000:0000:0000:0000:0000:0001")).isEqualTo("2001:db8::1");
		assertThat(ClientAddresses.normalize("2001:db8:0:0:1:0:0:1")).isEqualTo("2001:db8::1:0:0:1");
		assertThat(ClientAddresses.normalize("2001:db8:0:1:1:1:1:1")).isEqualTo("2001:db8:0:1:1:1:1:1");
		assertThat(ClientAddresses.normalize("::1")).isEqualTo("::1");
		assertThat(ClientAddresses.normalize("::")).isEqualTo("::");
		assertThat(ClientAddresses.normalize("1::")).isEqualTo("1::");
		assertThat(ClientAddresses.normalize("fe80::0:0:0:1")).isEqualTo("fe80::1");
		assertThat(ClientAddresses.normalize("1:2:3:4:5:6:7:8")).isEqualTo("1:2:3:4:5:6:7:8");
		// a single zero group is not shortened
		assertThat(ClientAddresses.normalize("1:0:2:3:4:5:6:7")).isEqualTo("1:0:2:3:4:5:6:7");
	}

	@Test
	void anIpv4MappedAddressIsTheIpv4Address() {
		assertThat(ClientAddresses.normalize("::ffff:203.0.113.7")).isEqualTo("203.0.113.7");
		assertThat(ClientAddresses.normalize("::FFFF:cb00:7107")).isEqualTo("203.0.113.7");
		assertThat(ClientAddresses.normalize("0:0:0:0:0:ffff:1.2.3.4")).isEqualTo("1.2.3.4");
	}

	@Test
	void anEmbeddedIpv4TailIsAcceptedInTheLastPlaceOnly() {
		assertThat(ClientAddresses.normalize("64:ff9b::192.0.2.33")).isEqualTo("64:ff9b::c000:221");
		assertThat(ClientAddresses.normalize("1.2.3.4::")).isNull();
		assertThat(ClientAddresses.normalize("::1.2.3.4:1")).isNull();
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = { " ", "1.2.3", "1.2.3.4.5", "256.1.1.1", "1.2.3.-4", "01.2.3.4", "1.2.3.04", "1.2.3.4 ", " 1.2.3.4", "1.2.3.4, 5.6.7.8",
			"1.2.3.4:80", "[2001:db8::1]", "[2001:db8::1]:443", "2001:db8::1%eth0", "2001:db8::1/64", "2001:db8:::1", "2001::db8::1",
			"1:2:3:4:5:6:7", "1:2:3:4:5:6:7:8:9", "1:2:3:4:5:6:7::8", "12345::1", "g::1", ":1", "1:", ":::", "1.2.3.4/32", "localhost",
			"example.org", "0x7f.0.0.1", "127.1", "١٢٣.١.١.١", "1.2.3.4\n", "1.2.3.4\r\nX-Evil: 1", "::ffff:1.2.3", "1:2:3:4:5:6:1.2.3.4:5",
			"2001:db8::1 2001:db8::2", "fe80::1%1" })
	void anythingElseIsRefused(String value) {
		assertThat(ClientAddresses.normalize(value)).isNull();
	}

	@Test
	void aTooLongValueIsRefused() {
		assertThat(ClientAddresses.normalize("1".repeat(46))).isNull();
		assertThat(ClientAddresses.normalize("1:".repeat(40) + "1")).isNull();
	}

}

package com.nemaz.school.common.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The key of per-address limits: IPv4 as is, IPv6 by its /64 network, nothing looked up. */
class ClientAddressBucketTest {

	@Test
	void ipv4IsKeptAndIpv6IsCutToItsSlash64() {
		assertThat(ClientRequests.addressBucket("10.1.2.3")).isEqualTo("v4:10.1.2.3");
		assertThat(ClientRequests.addressBucket("2001:db8:1:2::1")).isEqualTo("v6:20010db800010002");
		assertThat(ClientRequests.addressBucket("2001:db8:1:2:ffff:ffff:ffff:ffff")).isEqualTo("v6:20010db800010002");
		assertThat(ClientRequests.addressBucket("[2001:db8:1:2::abcd]")).isEqualTo("v6:20010db800010002");
		assertThat(ClientRequests.addressBucket("2001:db8:1:3::1")).isNotEqualTo(ClientRequests.addressBucket("2001:db8:1:2::1"));
		// an IPv4-mapped IPv6 address is the IPv4 client
		assertThat(ClientRequests.addressBucket("::ffff:10.1.2.3")).isEqualTo("v4:10.1.2.3");
	}

	@Test
	void absentAndNonLiteralValuesNeverTriggerALookup() {
		assertThat(ClientRequests.addressBucket(null)).isNull();
		assertThat(ClientRequests.addressBucket("  ")).isNull();
		assertThat(ClientRequests.addressBucket("example.org")).isEqualTo("example.org");
	}

}

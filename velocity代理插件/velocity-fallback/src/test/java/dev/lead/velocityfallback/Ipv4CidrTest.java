package dev.lead.velocityfallback;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import org.junit.jupiter.api.Test;

class Ipv4CidrTest {

    @Test
    void containsAddressesInsideSlash21() throws Exception {
        Ipv4Cidr cidr = Ipv4Cidr.parse("10.202.8.0/21");

        assertTrue(cidr.contains(InetAddress.getByName("10.202.8.155")));
        assertTrue(cidr.contains(InetAddress.getByName("10.202.8.186")));
        assertTrue(cidr.contains(InetAddress.getByName("10.202.15.255")));
    }

    @Test
    void rejectsAddressesOutsideSlash21() throws Exception {
        Ipv4Cidr cidr = Ipv4Cidr.parse("10.202.8.0/21");

        assertFalse(cidr.contains(InetAddress.getByName("10.202.7.255")));
        assertFalse(cidr.contains(InetAddress.getByName("10.202.16.1")));
        assertFalse(cidr.contains(InetAddress.getByName("10.203.8.1")));
    }

    @Test
    void slash32MatchesExactlyOneAddress() throws Exception {
        Ipv4Cidr cidr = Ipv4Cidr.parse("10.202.8.155/32");

        assertTrue(cidr.contains(InetAddress.getByName("10.202.8.155")));
        assertFalse(cidr.contains(InetAddress.getByName("10.202.8.156")));
    }

    @Test
    void rejectsInvalidPrefix() {
        assertThrows(IllegalArgumentException.class, () -> Ipv4Cidr.parse("10.0.0.0/33"));
        assertThrows(IllegalArgumentException.class, () -> Ipv4Cidr.parse("10.0.0.0/-1"));
    }

    @Test
    void rejectsMissingPartsAndIpv6() {
        assertThrows(IllegalArgumentException.class, () -> Ipv4Cidr.parse("10.0.0.0"));
        assertThrows(IllegalArgumentException.class, () -> Ipv4Cidr.parse("10.0.0.0/"));
        assertThrows(IllegalArgumentException.class, () -> Ipv4Cidr.parse("2001:db8::/32"));
    }
}

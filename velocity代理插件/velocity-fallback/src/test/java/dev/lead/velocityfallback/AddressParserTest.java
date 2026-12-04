package dev.lead.velocityfallback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;

class AddressParserTest {

    @Test
    void parsesHostnameAndPort() {
        InetSocketAddress address = AddressParser.parse("frp.example.com:25566");

        assertEquals("frp.example.com", address.getHostString());
        assertEquals(25566, address.getPort());
        assertTrue(address.isUnresolved());
    }

    @Test
    void parsesBracketedIpv6() {
        InetSocketAddress address = AddressParser.parse("[::1]:25565");

        assertEquals("::1", address.getHostString());
        assertEquals(25565, address.getPort());
    }

    @Test
    void trimsWhitespace() {
        InetSocketAddress address = AddressParser.parse("  127.0.0.1:25565  ");

        assertEquals("127.0.0.1", address.getHostString());
        assertEquals(25565, address.getPort());
    }

    @Test
    void rejectsMissingPort() {
        assertThrows(IllegalArgumentException.class, () -> AddressParser.parse("example.com"));
        assertThrows(IllegalArgumentException.class, () -> AddressParser.parse("example.com:"));
        assertThrows(IllegalArgumentException.class, () -> AddressParser.parse(":25565"));
    }

    @Test
    void rejectsInvalidPort() {
        assertThrows(IllegalArgumentException.class, () -> AddressParser.parse("example.com:0"));
        assertThrows(IllegalArgumentException.class, () -> AddressParser.parse("example.com:70000"));
        assertThrows(IllegalArgumentException.class, () -> AddressParser.parse("example.com:abc"));
    }

    @Test
    void requiresBracketsForIpv6() {
        assertThrows(IllegalArgumentException.class, () -> AddressParser.parse("::1:25565"));
        assertThrows(IllegalArgumentException.class, () -> AddressParser.parse("[::1]25565"));
    }

    @Test
    void rejectsWhitespaceInHost() {
        assertThrows(IllegalArgumentException.class,
                () -> AddressParser.parse("exa mple.com:25565"));
    }
}

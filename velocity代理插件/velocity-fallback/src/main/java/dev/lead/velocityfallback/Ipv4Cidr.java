package dev.lead.velocityfallback;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Objects;

/**
 * A single IPv4 CIDR block, used to decide whether a player's real address is on the campus
 * network.
 */
public final class Ipv4Cidr {

    private final int network;
    private final int mask;
    private final int prefixLength;

    private Ipv4Cidr(int network, int mask, int prefixLength) {
        this.network = network;
        this.mask = mask;
        this.prefixLength = prefixLength;
    }

    public static Ipv4Cidr parse(String text) {
        Objects.requireNonNull(text, "text");
        String value = text.trim();
        int slash = value.indexOf('/');
        if (slash <= 0 || slash == value.length() - 1) {
            throw new IllegalArgumentException("CIDR must look like 10.0.0.0/8: " + text);
        }

        String hostPart = value.substring(0, slash);
        String prefixPart = value.substring(slash + 1);
        int prefixLength;
        try {
            prefixLength = Integer.parseInt(prefixPart);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid CIDR prefix in " + text, e);
        }
        if (prefixLength < 0 || prefixLength > 32) {
            throw new IllegalArgumentException("CIDR prefix must be between 0 and 32: " + text);
        }

        InetAddress address;
        try {
            address = InetAddress.getByName(hostPart);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Invalid CIDR address in " + text, e);
        }
        if (!(address instanceof Inet4Address)) {
            throw new IllegalArgumentException("Only IPv4 CIDRs are supported: " + text);
        }

        int mask = prefixLength == 0 ? 0 : 0xFFFFFFFF << (32 - prefixLength);
        int network = toInt(address.getAddress()) & mask;
        return new Ipv4Cidr(network, mask, prefixLength);
    }

    public boolean contains(InetAddress address) {
        return address instanceof Inet4Address
                && (toInt(address.getAddress()) & mask) == network;
    }

    public int prefixLength() {
        return prefixLength;
    }

    @Override
    public String toString() {
        return toDotted(network) + "/" + prefixLength;
    }

    private static int toInt(byte[] bytes) {
        return (bytes[0] & 0xFF) << 24
                | (bytes[1] & 0xFF) << 16
                | (bytes[2] & 0xFF) << 8
                | (bytes[3] & 0xFF);
    }

    private static String toDotted(int value) {
        return ((value >>> 24) & 0xFF) + "."
                + ((value >>> 16) & 0xFF) + "."
                + ((value >>> 8) & 0xFF) + "."
                + (value & 0xFF);
    }
}

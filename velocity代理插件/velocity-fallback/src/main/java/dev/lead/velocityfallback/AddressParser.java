package dev.lead.velocityfallback;

import java.net.InetSocketAddress;
import java.util.Objects;

/**
 * Parses the {@code fallback-address} values from the plugin configuration.
 *
 * <p>Accepted forms are {@code host:port} and, for IPv6 literals,
 * {@code [address]:port}.</p>
 */
public final class AddressParser {

    private AddressParser() {
    }

    public static InetSocketAddress parse(String input) {
        Objects.requireNonNull(input, "input");
        String value = input.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("address must not be empty");
        }

        String host;
        String portText;
        if (value.startsWith("[")) {
            int closingBracket = value.indexOf(']');
            if (closingBracket < 0) {
                throw new IllegalArgumentException("missing ']' in IPv6 address: " + input);
            }
            host = value.substring(1, closingBracket);
            String rest = value.substring(closingBracket + 1);
            if (!rest.startsWith(":")) {
                throw new IllegalArgumentException("missing port in address: " + input);
            }
            portText = rest.substring(1);
        } else {
            int lastColon = value.lastIndexOf(':');
            if (lastColon <= 0 || lastColon == value.length() - 1) {
                throw new IllegalArgumentException(
                        "expected host:port (IPv6 must use [address]:port): " + input);
            }
            host = value.substring(0, lastColon);
            portText = value.substring(lastColon + 1);
            if (host.indexOf(':') >= 0) {
                throw new IllegalArgumentException(
                        "IPv6 addresses must use [address]:port: " + input);
            }
        }

        host = host.trim();
        if (host.isEmpty() || host.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("invalid host in address: " + input);
        }

        int port;
        try {
            port = Integer.parseInt(portText.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("invalid port in address: " + input, e);
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port must be between 1 and 65535: " + input);
        }

        return InetSocketAddress.createUnresolved(host, port);
    }
}

package dev.lead.joinquitbroadcast;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;

/**
 * Encodes a join/quit/switch event and sends it to every backend server.
 *
 * <p>Wire format (all big-endian, matching {@code DataInputStream}):
 *
 * <pre>
 * byte   protocol version (1)
 * byte   event type (1 = join, 2 = quit, 3 = switch)
 * long   player UUID most-significant bits
 * long   player UUID least-significant bits
 * UTF    player name
 * int    network online count
 * </pre>
 *
 * <p>The same format is decoded by {@code JoinQuitDisplay} on the Paper side. Keep both copies in
 * sync when changing it.
 */
final class EventSender {

    /**
     * 15 characters: Minecraft 1.8.8 rejects custom-payload channel names longer than 20.
     * This must match {@code JoinQuitDisplay.CHANNEL} on the Paper side.
     */
    static final String CHANNEL_ID = "jqdisplay:event";
    static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.from(CHANNEL_ID);
    static final byte PROTOCOL_VERSION = 1;

    private final ProxyServer proxy;
    private final Logger logger;

    EventSender(ProxyServer proxy, Logger logger) {
        this.proxy = proxy;
        this.logger = logger;
    }

    void send(EventType type, Player player, int online) {
        byte[] payload = encode(type, player.getUniqueId(), player.getUsername(), online);

        for (RegisteredServer server : proxy.getAllServers()) {
            String serverName = server.getServerInfo().getName();
            try {
                boolean sent = server.sendPluginMessage(CHANNEL, payload);
                if (!sent && !server.getPlayersConnected().isEmpty()) {
                    // A backend with players should accept the message. This usually means the
                    // Paper plugin is missing or failed to register the incoming channel.
                    logger.warn(
                            "Server {} did not accept the {} event for {} on channel {} (is JoinQuitDisplay installed and enabled?)",
                            serverName, type, player.getUsername(), CHANNEL_ID);
                }
            } catch (RuntimeException e) {
                logger.warn(
                        "Failed to send {} event for {} to server {}",
                        type, player.getUsername(), serverName, e);
            }
        }
    }

    static byte[] encode(EventType type, UUID uuid, String playerName, int online) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(40);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(PROTOCOL_VERSION);
            out.writeByte(type.id);
            out.writeLong(uuid.getMostSignificantBits());
            out.writeLong(uuid.getLeastSignificantBits());
            out.writeUTF(playerName);
            out.writeInt(Math.max(0, online));
        } catch (IOException e) {
            // ByteArrayOutputStream does not throw; this only guards the DataOutputStream contract.
            throw new IllegalStateException("Failed to encode join/quit event", e);
        }
        return bytes.toByteArray();
    }
}

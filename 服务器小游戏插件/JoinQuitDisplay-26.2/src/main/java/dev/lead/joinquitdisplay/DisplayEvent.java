package dev.lead.joinquitdisplay;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.UUID;

/**
 * A join/quit/switch event received from the Velocity proxy.
 *
 * <p>Wire format, kept in sync with {@code EventSender} on the Velocity side:
 * protocol byte, type byte, UUID (two longs), UTF name, int online count.
 *
 * <p>The channel name is deliberately short ({@code jqdisplay:event}, 15 chars) because the
 * 1.8.8 custom-payload packet only allows channel names up to 20 characters.
 */
final class DisplayEvent {

    static final byte PROTOCOL_VERSION = 1;
    static final int MAX_NAME_LENGTH = 64;

    enum Type {
        JOIN(1),
        QUIT(2),
        /** A backend switch: cancel any pending local display, but do not broadcast. */
        SWITCH(3);

        private final int id;

        Type(int id) {
            this.id = id;
        }

        int id() {
            return id;
        }

        static Type fromId(int id) {
            for (Type type : values()) {
                if (type.id == id) {
                    return type;
                }
            }
            return null;
        }
    }

    private final Type type;
    private final UUID playerId;
    private final String playerName;
    private final int online;

    private DisplayEvent(Type type, UUID playerId, String playerName, int online) {
        this.type = type;
        this.playerId = playerId;
        this.playerName = playerName;
        this.online = online;
    }

    Type type() {
        return type;
    }

    UUID playerId() {
        return playerId;
    }

    String playerName() {
        return playerName;
    }

    int online() {
        return online;
    }

    /** Returns {@code null} for a malformed or unsupported payload. */
    static DisplayEvent decode(byte[] data) {
        // version + type + uuid + UTF length + online count
        if (data == null || data.length < 1 + 1 + 16 + 2 + 4) {
            return null;
        }

        try {
            ByteArrayInputStream bytes = new ByteArrayInputStream(data);
            DataInputStream in = new DataInputStream(bytes);

            int version = in.readUnsignedByte();
            if (version != PROTOCOL_VERSION) {
                return null;
            }

            Type type = Type.fromId(in.readUnsignedByte());
            if (type == null) {
                return null;
            }

            UUID playerId = new UUID(in.readLong(), in.readLong());
            String playerName = in.readUTF();
            if (playerName.isEmpty() || playerName.length() > MAX_NAME_LENGTH) {
                return null;
            }

            int online = in.readInt();
            return new DisplayEvent(type, playerId, playerName, Math.max(0, online));
        } catch (IOException e) {
            return null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}

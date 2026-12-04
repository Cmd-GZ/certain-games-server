package dev.lead.joinquitbroadcast;

import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.ChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;

/**
 * Dependency-free checks for {@link JoinQuitNotifier} using dynamic proxies for the Velocity API
 * interfaces. Run with {@code java -cp ... dev.lead.joinquitbroadcast.JoinQuitNotifierTest}.
 */
public final class JoinQuitNotifierTest {

    private static int failures;

    public static void main(String[] args) {
        joinIsSentOnlyAfterPostConnect();
        switchIsSentAfterPostConnect();
        quitWithoutAnnouncedJoinIsSilent();
        quitAfterAnnouncedJoinCarriesNetworkCount();
        duplicatePostConnectSendsOnce();
        pendingJoinSurvivesEarlySwitch();

        if (failures > 0) {
            System.out.println(failures + " check(s) failed");
            System.exit(1);
        }
        System.out.println("all checks passed");
    }

    private static void joinIsSentOnlyAfterPostConnect() {
        World world = new World();
        Player player = world.player("Alice");
        world.playersOnline = 1;

        world.notifier.onServerConnected(new ServerConnectedEvent(player, world.server("lobby"), null));
        check("join: nothing sent during the configuration phase", world.sent.isEmpty());

        world.notifier.onServerPostConnect(new ServerPostConnectEvent(player, null));
        check("join: one event per backend", world.sent.size() == 2);
        Sent first = world.sent.get(0);
        check("join: type JOIN", first.type == EventType.JOIN.id);
        check("join: network count 1", first.online == 1);
        check("join: player name", first.name.equals("Alice"));
    }

    private static void switchIsSentAfterPostConnect() {
        World world = new World();
        Player player = world.player("Bob");
        world.playersOnline = 3;

        world.notifier.onServerConnected(
                new ServerConnectedEvent(player, world.server("survival"), world.server("lobby")));
        check("switch: nothing sent during the configuration phase", world.sent.isEmpty());

        world.notifier.onServerPostConnect(
                new ServerPostConnectEvent(player, world.server("lobby")));
        check("switch: one event per backend", world.sent.size() == 2);
        check("switch: type SWITCH", world.sent.get(0).type == EventType.SWITCH.id);
        check("switch: network count 3", world.sent.get(0).online == 3);
    }

    private static void quitWithoutAnnouncedJoinIsSilent() {
        World world = new World();
        Player player = world.player("Cara");
        world.playersOnline = 1;

        world.notifier.onServerConnected(new ServerConnectedEvent(player, world.server("lobby"), null));
        world.playersOnline = 0;
        world.offline();
        world.notifier.onDisconnect(new DisconnectEvent(player, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));

        check("quit-before-play: no quit for a player who was never announced", world.sent.isEmpty());
    }

    private static void quitAfterAnnouncedJoinCarriesNetworkCount() {
        World world = new World();
        Player player = world.player("Dan");
        world.playersOnline = 2;

        world.notifier.onServerConnected(new ServerConnectedEvent(player, world.server("lobby"), null));
        world.notifier.onServerPostConnect(new ServerPostConnectEvent(player, null));
        world.sent.clear();

        world.playersOnline = 1;
        world.offline();
        world.notifier.onDisconnect(new DisconnectEvent(player, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));

        check("quit: one event per backend", world.sent.size() == 2);
        check("quit: type QUIT", world.sent.get(0).type == EventType.QUIT.id);
        check("quit: network count 1", world.sent.get(0).online == 1);
    }

    private static void duplicatePostConnectSendsOnce() {
        World world = new World();
        Player player = world.player("Eve");
        world.playersOnline = 1;

        world.notifier.onServerConnected(new ServerConnectedEvent(player, world.server("lobby"), null));
        world.notifier.onServerPostConnect(new ServerPostConnectEvent(player, null));
        world.notifier.onServerPostConnect(new ServerPostConnectEvent(player, null));

        check("duplicate post-connect: still one event per backend", world.sent.size() == 2);
    }

    private static void pendingJoinSurvivesEarlySwitch() {
        World world = new World();
        Player player = world.player("Fay");
        world.playersOnline = 1;

        world.notifier.onServerConnected(new ServerConnectedEvent(player, world.server("lobby"), null));
        // The player is moved to another backend before the play phase was reached.
        world.notifier.onServerConnected(
                new ServerConnectedEvent(player, world.server("survival"), world.server("lobby")));
        world.notifier.onServerPostConnect(new ServerPostConnectEvent(player, null));

        check("early switch: the network join is still announced", world.sent.size() == 2);
        check("early switch: type JOIN wins", world.sent.get(0).type == EventType.JOIN.id);
    }

    // ---------------------------------------------------------------------------------------

    private static void check(String label, boolean condition) {
        if (condition) {
            System.out.println("PASS " + label);
        } else {
            failures++;
            System.out.println("FAIL " + label);
        }
    }

    private static final class Sent {
        final byte type;
        final int online;
        final String name;

        Sent(byte type, int online, String name) {
            this.type = type;
            this.online = online;
            this.name = name;
        }
    }

    private static final class World {
        final List<Sent> sent = new ArrayList<>();
        final Map<String, RegisteredServer> servers = new LinkedHashMap<>();
        int playersOnline;
        boolean playerOnline = true;

        final JoinQuitNotifier notifier;

        World() {
            server("lobby");
            server("survival");
            notifier = new JoinQuitNotifier(proxy(), noopLogger());
        }

        RegisteredServer server(String name) {
            return servers.computeIfAbsent(name, key -> (RegisteredServer) proxyFor(
                    RegisteredServer.class,
                    (method, args) -> switch (method.getName()) {
                        case "getServerInfo" -> serverInfo(key);
                        case "getPlayersConnected" -> playerOnline ? List.of(player("Alice")) : List.of();
                        case "sendPluginMessage" -> {
                            record((ChannelIdentifier) args[0], (byte[]) args[1]);
                            yield true;
                        }
                        default -> defaultValue(method);
                    }));
        }

        Player player(String name) {
            UUID id = UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return (Player) proxyFor(Player.class, (method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "getUsername" -> name;
                case "getCurrentServer" -> Optional.empty();
                default -> defaultValue(method);
            });
        }

        ProxyServer proxy() {
            return (ProxyServer) proxyFor(ProxyServer.class, (method, args) -> switch (method.getName()) {
                case "getAllServers" -> new ArrayList<>(servers.values());
                case "getPlayerCount" -> playersOnline;
                case "getPlayer" -> playerOnline
                        ? Optional.of(player("Alice"))
                        : Optional.empty();
                default -> defaultValue(method);
            });
        }

        void offline() {
            playerOnline = false;
        }

        private void record(ChannelIdentifier channel, byte[] payload) {
            if (!"jqdisplay:event".equals(channel.getId())) {
                throw new IllegalStateException("unexpected channel " + channel.getId());
            }
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
                byte protocol = in.readByte();
                if (protocol != 1) {
                    throw new IllegalStateException("unexpected protocol " + protocol);
                }
                byte type = in.readByte();
                in.readLong();
                in.readLong();
                String name = in.readUTF();
                int online = in.readInt();
                sent.add(new Sent(type, online, name));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }

        private static ServerInfo serverInfo(String name) {
            return new ServerInfo(name, new java.net.InetSocketAddress("127.0.0.1", 25565));
        }
    }

    private static Logger noopLogger() {
        return (Logger) proxyFor(Logger.class, (method, args) -> {
            if (method.getReturnType() == boolean.class) {
                return false;
            }
            return null;
        });
    }

    @FunctionalInterface
    private interface Handler {
        Object invoke(Method method, Object[] args) throws Throwable;
    }

    private static Object proxyFor(Class<?> type, Handler handler) {
        InvocationHandler invocationHandler = (proxy, method, args) -> {
            if ("toString".equals(method.getName())) {
                return type.getSimpleName() + "Proxy";
            }
            if ("hashCode".equals(method.getName())) {
                return System.identityHashCode(proxy);
            }
            if ("equals".equals(method.getName())) {
                return proxy == args[0];
            }
            return handler.invoke(method, args == null ? new Object[0] : args);
        };
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, invocationHandler);
    }

    private static Object defaultValue(Method method) {
        Class<?> returnType = method.getReturnType();
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        if (returnType == Collection.class) {
            return List.of();
        }
        return null;
    }
}

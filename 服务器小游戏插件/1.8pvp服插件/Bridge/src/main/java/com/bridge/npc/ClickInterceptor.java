package com.bridge.npc;

import com.bridge.BridgePlugin;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.server.v1_8_R3.PacketPlayInUseEntity;
import net.minecraft.server.v1_8_R3.PacketPlayInUseEntity.EnumEntityUseAction;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftPlayer;
import org.bukkit.entity.Player;

import java.lang.reflect.Field;

/**
 * Netty 拦截器：读取客户端“攻击/右键实体”的包，用来识别 NPC 点击。
 * 命中 NPC 时吞掉该包，避免真的打到实体。
 */
public class ClickInterceptor extends ChannelInboundHandlerAdapter {

    public static final String NAME = "bridge_npc_click";

    private static final Field ENTITY_ID_FIELD = field("a");

    private final BridgePlugin plugin;
    private final Player player;

    private static Field field(String name) {
        try {
            Field f = PacketPlayInUseEntity.class.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    private ClickInterceptor(BridgePlugin plugin, Player player) {
        this.plugin = plugin;
        this.player = player;
    }

    public static void inject(final BridgePlugin plugin, final Player player) {
        try {
            final Channel channel = channel(player);
            if (channel == null) {
                return;
            }
            channel.eventLoop().submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (channel.pipeline().get(NAME) == null) {
                            channel.pipeline().addBefore("packet_handler", NAME, new ClickInterceptor(plugin, player));
                        }
                    } catch (Throwable t) {
                        plugin.debug("注入 NPC 点击拦截器失败: " + t);
                    }
                }
            }).syncUninterruptibly();
        } catch (Throwable t) {
            plugin.debug("注入 NPC 点击拦截器失败: " + t);
        }
    }

    public static void uninject(Player player) {
        try {
            final Channel channel = channel(player);
            if (channel == null) {
                return;
            }
            channel.eventLoop().submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (channel.pipeline().get(NAME) != null) {
                            channel.pipeline().remove(NAME);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }).syncUninterruptibly();
        } catch (Throwable ignored) {
        }
    }

    private static Channel channel(Player player) {
        try {
            return ((CraftPlayer) player).getHandle().playerConnection.networkManager.channel;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (!(msg instanceof PacketPlayInUseEntity)) {
            ctx.fireChannelRead(msg);
            return;
        }
        final PacketPlayInUseEntity packet = (PacketPlayInUseEntity) msg;
        int entityId;
        try {
            entityId = ENTITY_ID_FIELD.getInt(packet);
        } catch (Throwable t) {
            ctx.fireChannelRead(msg);
            return;
        }
        if (plugin.npcs() == null) {
            ctx.fireChannelRead(msg);
            return;
        }
        final String npcId = plugin.npcs().renderer().npcAt(entityId);
        if (npcId == null) {
            ctx.fireChannelRead(msg);
            return;
        }
        EnumEntityUseAction action;
        try {
            action = packet.a();
        } catch (Throwable t) {
            action = EnumEntityUseAction.INTERACT;
        }
        final boolean rightClick = action != EnumEntityUseAction.ATTACK;
        Bukkit.getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                if (player.isOnline()) {
                    plugin.npcs().handleClick(player, npcId, rightClick);
                }
            }
        });
        // 吞掉包：不要 ctx.fireChannelRead(msg)
    }
}

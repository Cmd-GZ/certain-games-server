package com.npcmenu.npc;

import com.npcmenu.NpcMenuPlugin;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.server.v1_8_R3.PacketPlayInUseEntity;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftPlayer;
import org.bukkit.entity.Player;

import java.lang.reflect.Field;
import java.util.UUID;

/**
 * 拦截玩家发来的“使用实体”数据包，识别对 NPC 的左右键点击。
 * 注入在玩家 channel 的 packet_handler 之前。
 */
public class ClickInterceptor extends ChannelInboundHandlerAdapter {

    public static final String NAME = "npcmenu_click";

    private static Field entityIdField;

    static {
        try {
            entityIdField = PacketPlayInUseEntity.class.getDeclaredField("a");
            entityIdField.setAccessible(true);
        } catch (Throwable t) {
            entityIdField = null;
        }
    }

    private final NpcMenuPlugin plugin;
    private final UUID playerId;

    public ClickInterceptor(NpcMenuPlugin plugin, UUID playerId) {
        this.plugin = plugin;
        this.playerId = playerId;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (!(msg instanceof PacketPlayInUseEntity)) {
            ctx.fireChannelRead(msg);
            return;
        }
        final PacketPlayInUseEntity packet = (PacketPlayInUseEntity) msg;
        final int entityId = entityId(packet);
        if (entityId < 0) {
            ctx.fireChannelRead(msg);
            return;
        }
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.isOnline()) {
            ctx.fireChannelRead(msg);
            return;
        }
        final String key = plugin.getNpcRenderer().resolveKey(player, entityId);
        if (key == null) {
            ctx.fireChannelRead(msg);
            return;
        }
        final PacketPlayInUseEntity.EnumEntityUseAction action = packet.a();
        final boolean rightClick = action != PacketPlayInUseEntity.EnumEntityUseAction.ATTACK;
        final Player clicker = player;
        Bukkit.getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                if (!clicker.isOnline()) {
                    return;
                }
                com.npcmenu.data.NpcData npc = plugin.getNpcManager().byKey(key);
                if (npc == null) {
                    return;
                }
                plugin.getNpcManager().handleClick(clicker, npc, rightClick);
            }
        });
        // 不再继续传递，服务端不会把它当成真实实体交互
    }

    private static int entityId(PacketPlayInUseEntity packet) {
        if (entityIdField == null) {
            return -1;
        }
        try {
            return entityIdField.getInt(packet);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 给玩家注入拦截器。 */
    public static void inject(NpcMenuPlugin plugin, final Player player) {
        try {
            final Channel channel = ((CraftPlayer) player).getHandle().playerConnection.networkManager.channel;
            channel.eventLoop().submit(new Runnable() {
                @Override
                public void run() {
                    if (channel.pipeline().get(NAME) == null && channel.pipeline().get("packet_handler") != null) {
                        channel.pipeline().addBefore("packet_handler", NAME,
                                new ClickInterceptor(plugin, player.getUniqueId()));
                    }
                }
            });
        } catch (Throwable t) {
            plugin.getLogger().warning("注入点击拦截器失败: " + t);
        }
    }

    /** 玩家退出时移除。 */
    public static void uninject(final Player player) {
        try {
            final Channel channel = ((CraftPlayer) player).getHandle().playerConnection.networkManager.channel;
            channel.eventLoop().submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (channel.pipeline().get(NAME) != null) {
                            channel.pipeline().remove(NAME);
                        }
                    } catch (Throwable ignored) {
                        // 关闭中的连接
                    }
                }
            });
        } catch (Throwable ignored) {
            // 连接已经关闭
        }
    }
}

package com.coloryr.allmusic.server;

import com.coloryr.allmusic.server.core.AllMusic;
import net.kyori.adventure.platform.bungeecord.BungeeAudiences;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.bungeecord.BungeeComponentSerializer;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.plugin.Plugin;
import net.md_5.bungee.chat.ComponentSerializer;

import java.util.logging.Level;
import java.util.logging.Logger;

public class AllMusicBungee extends Plugin {
    public static AllMusicBungee plugin;
    public static BungeeAudiences adventure;

    @Override
    public void onEnable() {
        plugin = this;
        adventure = BungeeAudiences.create(this);
        if (!warmupChatSerializer()) {
            adventure.close();
            adventure = null;
            return;
        }
        AllMusic.log = new LogBungee();
        SideBungee side = new SideBungee();
        AllMusic.side = side;
        AllMusic.economy = side;

        AllMusic.init(getDataFolder());
        if (!AllMusic.isRun) {
            return;
        }

        ProxyServer proxy = ProxyServer.getInstance();
        proxy.registerChannel(AllMusic.channelBC);
        proxy.getPluginManager().registerCommand(this, new CommandBungee());
        proxy.getPluginManager().registerListener(this, new ListenerBungee());

        AllMusic.start();
    }

    @Override
    public void onDisable() {
        AllMusic.stop();
        if (adventure != null) {
            adventure.close();
            adventure = null;
        }
    }

    /**
     * 启动期触发一次聊天组件序列化，尽早载入 {@code ComponentSerializerImpl}。
     * <p>
     * 正常情况下该类会延后至第一位玩家接收插件聊天消息时才首次加载，
     * 若运行期发生热覆盖或插件包损坏，会直接导致发包线程抛出 {@link NoClassDefFoundError}
     * 并使玩家断开连接。
     */
    private boolean warmupChatSerializer() {
        try {
            Component sample = Component.text("warmup", NamedTextColor.YELLOW);
            ComponentSerializer.toString(BungeeComponentSerializer.get().serialize(sample));
            return true;
        } catch (Throwable t) {
            Logger logger = getLogger();
            if (logger == null && ProxyServer.getInstance() != null) {
                logger = ProxyServer.getInstance().getLogger();
            }
            if (logger != null) {
                logger.log(Level.SEVERE,
                        "聊天组件序列化器初始化失败，已中止启用（请确认未在运行期覆盖插件 JAR 并完整重启代理）", t);
            }
            return false;
        }
    }
}

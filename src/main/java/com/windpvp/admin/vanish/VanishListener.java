package com.windpvp.admin.vanish;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/** Proxy-level vanish behavior that needs no packets. */
public final class VanishListener {
    private final ProxyServer proxy;
    private final VanishManager vanish;
    private final VanishStore store;

    public VanishListener(ProxyServer proxy, VanishManager vanish, VanishStore store) {
        this.proxy = proxy;
        this.vanish = vanish;
        this.store = store;
    }

    @Subscribe
    public void onPostLogin(PostLoginEvent event) {
        Player player = event.getPlayer();
        store.rememberName(player.getUniqueId(), player.getUsername());
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        if (event.getPreviousServer() == null && vanish.isVanished(player.getUniqueId())) {
            player.sendMessage(Component.text("You are vanished.", NamedTextColor.GREEN));
        }
    }

    /** Keeps vanished players out of the server list's player count and hover sample. */
    @Subscribe
    public void onProxyPing(ProxyPingEvent event) {
        long hidden = proxy.getAllPlayers().stream()
                .filter(player -> vanish.isVanished(player.getUniqueId()))
                .count();
        if (hidden == 0) {
            return;
        }
        ServerPing ping = event.getPing();
        ServerPing.Builder builder = ping.asBuilder();
        ping.getPlayers().ifPresent(players -> {
            builder.onlinePlayers((int) Math.max(0, players.getOnline() - hidden));
            List<ServerPing.SamplePlayer> visible = players.getSample().stream()
                    .filter(sample -> !vanish.isVanished(sample.getId()))
                    .toList();
            builder.clearSamplePlayers().samplePlayers(visible);
        });
        event.setPing(builder.build());
    }
}

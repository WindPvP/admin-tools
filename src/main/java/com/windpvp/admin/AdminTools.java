package com.windpvp.admin;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.windpvp.admin.vanish.VanishCommand;
import com.windpvp.admin.vanish.VanishListener;
import com.windpvp.admin.vanish.VanishManager;
import com.windpvp.admin.vanish.VanishPacketListener;
import com.windpvp.admin.vanish.VanishStore;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.slf4j.Logger;

/**
 * Velocity entry point. Vanish lives entirely on the proxy: no backend plugin or database.
 * <p>
 * Other proxy plugins integrate through {@link #isVanished(UUID)} and
 * {@link #addVanishListener(BiConsumer)}. Both use only JDK and Velocity types, so a plugin
 * can call them reflectively without compiling against AdminTools.
 */
public final class AdminTools {
    private final ProxyServer proxy;
    private final Logger logger;
    private final VanishStore store;
    // Created here, not on ProxyInitializeEvent, so plugins initializing before this one
    // can already call isVanished and addVanishListener.
    private final VanishManager vanish;

    @Inject
    public AdminTools(ProxyServer proxy, Logger logger, @DataDirectory Path dataDirectory) {
        this.proxy = proxy;
        this.logger = logger;
        this.store = new VanishStore(dataDirectory, logger);
        store.load();
        this.vanish = new VanishManager(proxy, store, logger);
    }

    @Subscribe
    public void onInitialize(ProxyInitializeEvent event) {
        VanishPacketListener packets = new VanishPacketListener(proxy, vanish);
        vanish.setVisibilityHook(packets);
        PacketEvents.getAPI().getEventManager().registerListener(packets, PacketListenerPriority.HIGHEST);

        proxy.getEventManager().register(this, new VanishListener(proxy, vanish, store));
        CommandMeta meta = proxy.getCommandManager().metaBuilder("vanish").aliases("v").plugin(this).build();
        proxy.getCommandManager().register(meta, new VanishCommand(proxy, vanish, store));
        logger.info("Loaded {} vanished player(s)", store.vanishedCount());
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        store.close();
    }

    /** Whether the player with this UUID is vanished, online or not. */
    public boolean isVanished(UUID uuid) {
        return vanish.isVanished(uuid);
    }

    /**
     * Registers a callback run after an online player's vanish state changes, with
     * {@code true} when they vanished. It is not called for offline toggles.
     */
    public void addVanishListener(BiConsumer<Player, Boolean> listener) {
        vanish.addListener(listener);
    }
}

package com.windpvp.admin.vanish;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import org.slf4j.Logger;

/** Owns vanish state and tells the packet layer and other plugins when it changes. */
public final class VanishManager {
    /** Hides or reveals an online player in other players' clients. */
    public interface VisibilityHook {
        VisibilityHook NONE = new VisibilityHook() {
            @Override
            public void hide(Player target) {
            }

            @Override
            public void show(Player target) {
            }
        };

        void hide(Player target);

        void show(Player target);
    }

    private final ProxyServer proxy;
    private final VanishStore store;
    private final Logger logger;
    private final List<BiConsumer<Player, Boolean>> listeners = new CopyOnWriteArrayList<>();
    private volatile VisibilityHook hook = VisibilityHook.NONE;

    public VanishManager(ProxyServer proxy, VanishStore store, Logger logger) {
        this.proxy = proxy;
        this.store = store;
        this.logger = logger;
    }

    public void setVisibilityHook(VisibilityHook hook) {
        this.hook = hook;
    }

    public void addListener(BiConsumer<Player, Boolean> listener) {
        listeners.add(listener);
    }

    public boolean isVanished(UUID uuid) {
        return store.isVanished(uuid);
    }

    public boolean anyVanished() {
        return store.vanishedCount() > 0;
    }

    /** Vanished players are hidden from everyone except themselves. */
    public boolean isHiddenFrom(UUID target, UUID viewer) {
        return !target.equals(viewer) && store.isVanished(target);
    }

    /** Flips the player's state and returns whether they are now vanished. */
    public synchronized boolean toggle(UUID uuid, String name) {
        boolean vanish = !isVanished(uuid);
        setVanished(uuid, name, vanish);
        return vanish;
    }

    /** Returns whether the state changed. */
    public synchronized boolean setVanished(UUID uuid, String name, boolean vanish) {
        if (!store.setVanished(uuid, name, vanish)) {
            return false;
        }
        Optional<Player> online = proxy.getPlayer(uuid);
        if (online.isPresent()) {
            Player player = online.get();
            if (vanish) {
                hook.hide(player);
            } else {
                hook.show(player);
            }
            for (BiConsumer<Player, Boolean> listener : listeners) {
                try {
                    listener.accept(player, vanish);
                } catch (RuntimeException ex) {
                    logger.error("Vanish listener failed for {}", player.getUsername(), ex);
                }
            }
        }
        return true;
    }
}

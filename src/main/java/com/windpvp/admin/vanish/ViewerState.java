package com.windpvp.admin.vanish;

import com.github.retrooper.packetevents.util.Vector3d;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What one client has been sent. Entity tracking is only touched on that client's event loop;
 * the reported position is also read by other connections, so it is volatile.
 */
final class ViewerState {
    private final Map<Integer, TrackedPlayer> players = new HashMap<>();
    private int hiddenCount;

    // This client's own last reported location, used to place it when it unvanishes.
    volatile Vector3d ownPosition;
    volatile float ownYaw;
    volatile float ownPitch;

    TrackedPlayer track(TrackedPlayer player) {
        untrack(player.entityId);
        players.put(player.entityId, player);
        if (!player.shown) {
            hiddenCount++;
        }
        return player;
    }

    void untrack(int entityId) {
        TrackedPlayer removed = players.remove(entityId);
        if (removed != null && !removed.shown) {
            hiddenCount--;
        }
    }

    TrackedPlayer get(int entityId) {
        return players.get(entityId);
    }

    /** Whether an entity with this id is being withheld from the client. */
    boolean isWithheld(int entityId) {
        if (hiddenCount == 0) {
            return false;
        }
        TrackedPlayer player = players.get(entityId);
        return player != null && !player.shown;
    }

    boolean hasWithheld() {
        return hiddenCount > 0;
    }

    void setShown(TrackedPlayer player, boolean shown) {
        if (player.shown != shown) {
            player.shown = shown;
            hiddenCount += shown ? -1 : 1;
        }
    }

    List<TrackedPlayer> byUuid(UUID uuid) {
        List<TrackedPlayer> matches = new ArrayList<>(1);
        for (TrackedPlayer player : players.values()) {
            if (player.uuid.equals(uuid)) {
                matches.add(player);
            }
        }
        return matches;
    }

    /** The client starts a new world on join and respawn; the backend respawns what it sees. */
    void clearEntities() {
        players.clear();
        hiddenCount = 0;
    }
}

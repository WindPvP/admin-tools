package com.windpvp.admin.vanish;

import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.util.Vector3d;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A player entity the backend has spawned for one viewer, with what is needed to spawn it
 * again on unvanish: the backend still thinks the viewer can see it and won't resend it.
 */
final class TrackedPlayer {
    final int entityId;
    final UUID uuid;
    Vector3d position;
    float yaw;
    float pitch;
    float headYaw;
    /** Whether the viewer's client has the entity right now. */
    boolean shown;

    private final Map<Integer, EntityData<?>> metadata = new LinkedHashMap<>();
    private final Map<EquipmentSlot, Equipment> equipment = new EnumMap<>(EquipmentSlot.class);

    TrackedPlayer(int entityId, UUID uuid, Vector3d position, float yaw, float pitch, float headYaw) {
        this.entityId = entityId;
        this.uuid = uuid;
        this.position = position;
        this.yaw = yaw;
        this.pitch = pitch;
        this.headYaw = headYaw;
    }

    /** Keeps the latest value of each metadata index, so the full state can be replayed. */
    void mergeMetadata(List<EntityData<?>> data) {
        for (EntityData<?> entry : data) {
            metadata.put(entry.getIndex(), entry);
        }
    }

    void mergeEquipment(List<Equipment> items) {
        for (Equipment item : items) {
            if (item.getSlot() != null) {
                equipment.put(item.getSlot(), item);
            }
        }
    }

    List<EntityData<?>> metadata() {
        return new ArrayList<>(metadata.values());
    }

    List<Equipment> equipment() {
        return new ArrayList<>(equipment.values());
    }
}

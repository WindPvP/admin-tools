package com.windpvp.admin.vanish;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.protocol.world.Location;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAttachEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCollectItem;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMovement;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityStatus;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHurtAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfo;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRemoveEntityEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnPlayer;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTabComplete;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUseBed;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.player.TabList;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Hides vanished players in each client by filtering what the proxy sends it: tab list
 * entries, the player entity and everything about that entity, and tab-complete names.
 * <p>
 * The backend doesn't know about vanish and keeps treating the player as visible, so on
 * unvanish it won't spawn them again. Instead, every player entity a client has been sent is
 * tracked here with its latest metadata and equipment, and is re-spawned from that.
 */
public final class VanishPacketListener implements PacketListener, VanishManager.VisibilityHook {
    private final ProxyServer proxy;
    private final VanishManager vanish;
    // Keyed by connection, so a duplicate login can't touch the active session's state.
    private final Map<User, ViewerState> states = new ConcurrentHashMap<>();

    public VanishPacketListener(ProxyServer proxy, VanishManager vanish) {
        this.proxy = proxy;
        this.vanish = vanish;
    }

    @Override
    public void onUserDisconnect(UserDisconnectEvent event) {
        states.remove(event.getUser());
    }

    /** Records where vanished players are, so they reappear in the right place. */
    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getConnectionState() != ConnectionState.PLAY
                || !WrapperPlayClientPlayerFlying.isFlying(event.getPacketType())) {
            return;
        }
        User user = event.getUser();
        UUID uuid = user.getUUID();
        if (uuid == null || !vanish.isVanished(uuid)) {
            return;
        }
        WrapperPlayClientPlayerFlying flying = new WrapperPlayClientPlayerFlying(event);
        ViewerState state = state(user);
        Location location = flying.getLocation();
        if (flying.hasPositionChanged()) {
            state.ownPosition = location.getPosition();
        }
        if (flying.hasRotationChanged()) {
            state.ownYaw = location.getYaw();
            state.ownPitch = location.getPitch();
        }
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getConnectionState() != ConnectionState.PLAY
                || !(event.getPacketType() instanceof PacketType.Play.Server type)) {
            return;
        }
        User user = event.getUser();
        UUID viewer = user.getUUID();
        if (viewer == null) {
            return;
        }
        ViewerState state = state(user);

        switch (type) {
            case JOIN_GAME, RESPAWN -> state.clearEntities();
            case SPAWN_PLAYER -> {
                WrapperPlayServerSpawnPlayer spawn = new WrapperPlayServerSpawnPlayer(event);
                TrackedPlayer player = new TrackedPlayer(spawn.getEntityId(), spawn.getUUID(),
                        spawn.getPosition(), spawn.getYaw(), spawn.getPitch(), spawn.getYaw());
                player.mergeMetadata(spawn.getEntityMetadata());
                onSpawn(event, state, player, viewer);
            }
            case SPAWN_ENTITY -> {
                WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(event);
                if (spawn.getEntityType() == EntityTypes.PLAYER && spawn.getUUID().isPresent()) {
                    onSpawn(event, state, new TrackedPlayer(spawn.getEntityId(), spawn.getUUID().get(),
                            spawn.getPosition(), spawn.getYaw(), spawn.getPitch(), spawn.getHeadYaw()), viewer);
                }
            }
            case ENTITY_METADATA -> {
                WrapperPlayServerEntityMetadata metadata = new WrapperPlayServerEntityMetadata(event);
                TrackedPlayer player = state.get(metadata.getEntityId());
                if (player != null) {
                    player.mergeMetadata(metadata.getEntityMetadata());
                    if (!player.shown) {
                        event.setCancelled(true);
                    }
                }
            }
            case ENTITY_EQUIPMENT -> {
                WrapperPlayServerEntityEquipment equipment = new WrapperPlayServerEntityEquipment(event);
                TrackedPlayer player = state.get(equipment.getEntityId());
                if (player != null) {
                    player.mergeEquipment(equipment.getEquipment());
                    if (!player.shown) {
                        event.setCancelled(true);
                    }
                }
            }
            case ENTITY_HEAD_LOOK -> {
                if (state.hasWithheld()) {
                    WrapperPlayServerEntityHeadLook look = new WrapperPlayServerEntityHeadLook(event);
                    TrackedPlayer player = state.get(look.getEntityId());
                    if (player != null && !player.shown) {
                        player.headYaw = look.getHeadYaw();
                        event.setCancelled(true);
                    }
                }
            }
            case ENTITY_TELEPORT -> {
                if (state.hasWithheld()) {
                    WrapperPlayServerEntityTeleport teleport = new WrapperPlayServerEntityTeleport(event);
                    TrackedPlayer player = state.get(teleport.getEntityId());
                    if (player != null && !player.shown) {
                        player.position = teleport.getPosition();
                        event.setCancelled(true);
                    }
                }
            }
            case DESTROY_ENTITIES -> {
                for (int id : new WrapperPlayServerDestroyEntities(event).getEntityIds()) {
                    state.untrack(id);
                }
            }
            case ENTITY_RELATIVE_MOVE, ENTITY_RELATIVE_MOVE_AND_ROTATION, ENTITY_ROTATION,
                    ENTITY_POSITION_SYNC, ENTITY_MOVEMENT, ENTITY_VELOCITY, ENTITY_ANIMATION,
                    ENTITY_STATUS, HURT_ANIMATION, ENTITY_EFFECT, REMOVE_ENTITY_EFFECT,
                    UPDATE_ATTRIBUTES, USE_BED, SET_PASSENGERS, ATTACH_ENTITY, COLLECT_ITEM -> {
                // The client ignores these for an entity it doesn't have, but they would still
                // reveal that someone is there to a modified client.
                if (state.hasWithheld() && isAboutWithheld(type, event, state)) {
                    event.setCancelled(true);
                }
            }
            case PLAYER_INFO -> filterLegacyTabList(event, viewer);
            case PLAYER_INFO_UPDATE -> filterTabList(event, viewer);
            case TAB_COMPLETE -> filterTabComplete(event, viewer);
            default -> {
            }
        }
    }

    @Override
    public void hide(Player target) {
        UUID uuid = target.getUniqueId();
        forEachViewer(target, (user, viewer) -> {
            if (!vanish.isHiddenFrom(uuid, viewer.getUniqueId())) {
                return; // Unvanished again before this ran.
            }
            if (user.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_19_3)) {
                user.sendPacketSilently(new WrapperPlayServerPlayerInfoRemove(uuid));
            } else {
                user.sendPacketSilently(new WrapperPlayServerPlayerInfo(WrapperPlayServerPlayerInfo.Action.REMOVE_PLAYER,
                        new WrapperPlayServerPlayerInfo.PlayerData(null, new UserProfile(uuid, target.getUsername()), null, 0)));
            }
            ViewerState state = states.get(user);
            if (state == null) {
                return;
            }
            List<Integer> ids = new ArrayList<>();
            for (TrackedPlayer player : state.byUuid(uuid)) {
                if (player.shown) {
                    state.setShown(player, false);
                    ids.add(player.entityId);
                }
            }
            if (!ids.isEmpty()) {
                user.sendPacketSilently(new WrapperPlayServerDestroyEntities(ids.stream().mapToInt(Integer::intValue).toArray()));
            }
        });
    }

    @Override
    public void show(Player target) {
        UUID uuid = target.getUniqueId();
        User targetUser = PacketEvents.getAPI().getPlayerManager().getUser(target);
        ViewerState targetState = targetUser == null ? null : states.get(targetUser);
        forEachViewer(target, (user, viewer) -> {
            if (vanish.isHiddenFrom(uuid, viewer.getUniqueId())) {
                return; // Vanished again before this ran.
            }
            // Velocity still holds the entry the backend sent; sending it again re-adds it.
            TabList tabList = viewer.getTabList();
            boolean listed = tabList.getEntry(uuid).map(entry -> {
                tabList.removeEntry(uuid);
                tabList.addEntry(entry);
                return true;
            }).orElse(false);

            ViewerState state = states.get(user);
            if (state == null) {
                return;
            }
            for (TrackedPlayer player : state.byUuid(uuid)) {
                if (!player.shown) {
                    state.setShown(player, true);
                    // Spawning a player the client has no tab entry for crashes 1.8 clients.
                    if (listed) {
                        respawn(user, player, targetState);
                    }
                }
            }
        });
    }

    private ViewerState state(User user) {
        return states.computeIfAbsent(user, ignored -> new ViewerState());
    }

    private void onSpawn(PacketSendEvent event, ViewerState state, TrackedPlayer player, UUID viewer) {
        player.shown = !vanish.isHiddenFrom(player.uuid, viewer);
        state.track(player);
        if (!player.shown) {
            event.setCancelled(true);
        }
    }

    /** Runs the action on each other player's connection thread, in order with its packets. */
    private void forEachViewer(Player target, ViewerAction action) {
        for (Player viewer : proxy.getAllPlayers()) {
            if (viewer.getUniqueId().equals(target.getUniqueId())) {
                continue;
            }
            User user = PacketEvents.getAPI().getPlayerManager().getUser(viewer);
            if (user == null) {
                continue;
            }
            ChannelHelper.runInEventLoop(user.getChannel(), () -> {
                // Play packets can't be sent while a client is configuring for a new server;
                // the new server's packets are filtered as usual once it is done.
                if (user.getConnectionState() == ConnectionState.PLAY) {
                    action.run(user, viewer);
                }
            });
        }
    }

    private void respawn(User user, TrackedPlayer player, ViewerState targetState) {
        Vector3d position = player.position;
        float yaw = player.yaw;
        float pitch = player.pitch;
        float headYaw = player.headYaw;
        if (targetState != null && targetState.ownPosition != null) {
            position = targetState.ownPosition;
            yaw = targetState.ownYaw;
            pitch = targetState.ownPitch;
            headYaw = yaw;
        }

        ClientVersion version = user.getClientVersion();
        List<EntityData<?>> metadata = player.metadata();
        boolean metadataInSpawn = version.isOlderThan(ClientVersion.V_1_15);
        if (version.isNewerThanOrEquals(ClientVersion.V_1_20_2)) {
            user.sendPacketSilently(new WrapperPlayServerSpawnEntity(player.entityId, Optional.of(player.uuid),
                    EntityTypes.PLAYER, position, pitch, yaw, headYaw, 0, Optional.empty()));
        } else {
            user.sendPacketSilently(new WrapperPlayServerSpawnPlayer(player.entityId, player.uuid, position,
                    yaw, pitch, metadataInSpawn ? metadata : new ArrayList<>()));
        }
        if (!metadataInSpawn && !metadata.isEmpty()) {
            user.sendPacketSilently(new WrapperPlayServerEntityMetadata(player.entityId, metadata));
        }

        List<Equipment> equipment = player.equipment();
        if (!equipment.isEmpty()) {
            if (version.isNewerThanOrEquals(ClientVersion.V_1_16)) {
                user.sendPacketSilently(new WrapperPlayServerEntityEquipment(player.entityId, equipment));
            } else {
                // Older clients take one slot per packet.
                for (Equipment item : equipment) {
                    user.sendPacketSilently(new WrapperPlayServerEntityEquipment(player.entityId, List.of(item)));
                }
            }
        }
        user.sendPacketSilently(new WrapperPlayServerEntityHeadLook(player.entityId, headYaw));

        player.position = position;
        player.yaw = yaw;
        player.pitch = pitch;
        player.headYaw = headYaw;
    }

    private static boolean isAboutWithheld(PacketType.Play.Server type, PacketSendEvent event, ViewerState state) {
        return switch (type) {
            case ATTACH_ENTITY -> {
                WrapperPlayServerAttachEntity attach = new WrapperPlayServerAttachEntity(event);
                yield state.isWithheld(attach.getAttachedId()) || state.isWithheld(attach.getHoldingId());
            }
            case COLLECT_ITEM -> state.isWithheld(new WrapperPlayServerCollectItem(event).getCollectorEntityId());
            default -> state.isWithheld(entityId(type, event));
        };
    }

    private static int entityId(PacketType.Play.Server type, PacketSendEvent event) {
        return switch (type) {
            case ENTITY_RELATIVE_MOVE -> new WrapperPlayServerEntityRelativeMove(event).getEntityId();
            case ENTITY_RELATIVE_MOVE_AND_ROTATION -> new WrapperPlayServerEntityRelativeMoveAndRotation(event).getEntityId();
            case ENTITY_ROTATION -> new WrapperPlayServerEntityRotation(event).getEntityId();
            case ENTITY_POSITION_SYNC -> new WrapperPlayServerEntityPositionSync(event).getId();
            case ENTITY_MOVEMENT -> new WrapperPlayServerEntityMovement(event).getEntityId();
            case ENTITY_VELOCITY -> new WrapperPlayServerEntityVelocity(event).getEntityId();
            case ENTITY_ANIMATION -> new WrapperPlayServerEntityAnimation(event).getEntityId();
            case ENTITY_STATUS -> new WrapperPlayServerEntityStatus(event).getEntityId();
            case HURT_ANIMATION -> new WrapperPlayServerHurtAnimation(event).getEntityId();
            case ENTITY_EFFECT -> new WrapperPlayServerEntityEffect(event).getEntityId();
            case REMOVE_ENTITY_EFFECT -> new WrapperPlayServerRemoveEntityEffect(event).getEntityId();
            case UPDATE_ATTRIBUTES -> new WrapperPlayServerUpdateAttributes(event).getEntityId();
            case USE_BED -> new WrapperPlayServerUseBed(event).getEntityId();
            case SET_PASSENGERS -> new WrapperPlayServerSetPassengers(event).getEntityId();
            default -> throw new IllegalArgumentException(type.name());
        };
    }

    private void filterLegacyTabList(PacketSendEvent event, UUID viewer) {
        if (!vanish.anyVanished()) {
            return;
        }
        WrapperPlayServerPlayerInfo info = new WrapperPlayServerPlayerInfo(event);
        if (info.getAction() == WrapperPlayServerPlayerInfo.Action.REMOVE_PLAYER) {
            return;
        }
        List<WrapperPlayServerPlayerInfo.PlayerData> kept = new ArrayList<>();
        for (WrapperPlayServerPlayerInfo.PlayerData data : info.getPlayerDataList()) {
            UserProfile profile = data.getUserProfile();
            if (profile == null || !vanish.isHiddenFrom(profile.getUUID(), viewer)) {
                kept.add(data);
            }
        }
        applyFilter(event, kept.size(), info.getPlayerDataList().size(), () -> info.setPlayerDataList(kept));
    }

    private void filterTabList(PacketSendEvent event, UUID viewer) {
        if (!vanish.anyVanished()) {
            return;
        }
        WrapperPlayServerPlayerInfoUpdate info = new WrapperPlayServerPlayerInfoUpdate(event);
        List<WrapperPlayServerPlayerInfoUpdate.PlayerInfo> kept = new ArrayList<>();
        for (WrapperPlayServerPlayerInfoUpdate.PlayerInfo entry : info.getEntries()) {
            if (!vanish.isHiddenFrom(entry.getProfileId(), viewer)) {
                kept.add(entry);
            }
        }
        applyFilter(event, kept.size(), info.getEntries().size(), () -> info.setEntries(kept));
    }

    /** Hides vanished players' names from chat and command completion, except for staff. */
    private void filterTabComplete(PacketSendEvent event, UUID viewer) {
        Set<String> hidden = proxy.getAllPlayers().stream()
                .filter(player -> vanish.isHiddenFrom(player.getUniqueId(), viewer))
                .map(player -> player.getUsername().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        if (hidden.isEmpty() || proxy.getPlayer(viewer).map(p -> p.hasPermission(VanishCommand.PERMISSION)).orElse(false)) {
            return;
        }
        WrapperPlayServerTabComplete complete = new WrapperPlayServerTabComplete(event);
        List<WrapperPlayServerTabComplete.CommandMatch> kept = new ArrayList<>();
        for (WrapperPlayServerTabComplete.CommandMatch match : complete.getCommandMatches()) {
            if (!hidden.contains(match.getText().toLowerCase(Locale.ROOT))) {
                kept.add(match);
            }
        }
        if (kept.size() != complete.getCommandMatches().size()) {
            complete.setCommandMatches(kept);
            event.markForReEncode(true);
        }
    }

    private static void applyFilter(PacketSendEvent event, int kept, int total, Runnable rewrite) {
        if (kept == total) {
            return;
        }
        if (kept == 0) {
            event.setCancelled(true);
        } else {
            rewrite.run();
            event.markForReEncode(true);
        }
    }

    @FunctionalInterface
    private interface ViewerAction {
        void run(User user, Player viewer);
    }
}

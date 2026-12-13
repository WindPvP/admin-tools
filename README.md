# AdminTools

A Velocity proxy plugin with admin utilities. Vanish runs entirely on the proxy: nothing is
installed on the backends and no database is needed. Targets Velocity API `4.2.1-SNAPSHOT`
and requires Java 25 or newer.

## Install

1. Put [PacketEvents](https://github.com/retrooper/packetevents) for Velocity
   (`packetevents-velocity`, 2.15.1 or newer) in the proxy's `plugins` directory.
2. Put `target/admin-tools-2.0.0.jar` there too and restart the proxy.
3. Remove the old AdminTools JAR, its MySQL settings and ProtocolLib (if nothing else needs
   it) from every backend. A backend copy would still register `/vanish` there.

## Vanish

`/vanish [player]` (alias `/v`) toggles vanish for yourself, an online player, or an offline
player who has joined before. Requires `admintools.vanish`.

A vanished player is hidden from everyone else on every backend:

- their tab-list entry, body, held items and armor are not sent to other clients, nor are
  their movement, animations, effects or other entity updates;
- their name is removed from chat and command tab completion, except for players with
  `admintools.vanish`;
- they are left out of the server list's player count and hover sample;
- with VelocityJoinLeave installed, joining, switching servers and leaving are not
  announced. Vanishing announces a logout and unvanishing a login.

Unvanishing shows the player again straight away. The backend never knew they were
hidden, so it won't resend them; the proxy re-spawns them from what it last saw, at the
position their client last reported.

Vanish state is kept across restarts in `plugins/admintools/vanished.txt`. Names of players
who have joined are kept in `known-players.txt` so offline players can be toggled by name.

Not hidden, because the proxy can't see them: backend commands and plugins that list
players (`/list`, `/msg` targets and other plugins' messages), scoreboard teams, and
sounds or particles the backend plays at the player's location.

## Integration

Other proxy plugins can use two public methods on the plugin instance
(`proxy.getPluginManager().getPlugin("admintools")`). They use only JDK and Velocity types,
so callers can invoke them reflectively without compiling against AdminTools:

- `boolean isVanished(UUID uuid)`
- `void addVanishListener(BiConsumer<Player, Boolean> listener)`: called after an online
  player's vanish state changes, with `true` when they vanished.

Build and test with `mvn clean verify` using JDK 25 or newer.

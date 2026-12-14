package com.windpvp.admin.vanish;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/** {@code /vanish [player]}, alias {@code /v}. Toggles yourself, an online player, or an offline one. */
public final class VanishCommand implements SimpleCommand {
    public static final String PERMISSION = "admintools.vanish";

    private final ProxyServer proxy;
    private final VanishManager vanish;
    private final VanishStore store;

    public VanishCommand(ProxyServer proxy, VanishManager vanish, VanishStore store) {
        this.proxy = proxy;
        this.vanish = vanish;
        this.store = store;
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSource source = invocation.source();
        String[] args = invocation.arguments();

        if (args.length == 0) {
            if (!(source instanceof Player self)) {
                source.sendMessage(Component.text("Console must specify a player: /vanish <name>"));
                return;
            }
            notifyTarget(self, vanish.toggle(self.getUniqueId(), self.getUsername()));
            return;
        }

        Optional<Player> online = proxy.getPlayer(args[0]);
        if (online.isPresent()) {
            Player target = online.get();
            boolean vanished = vanish.toggle(target.getUniqueId(), target.getUsername());
            notifyTarget(target, vanished);
            if (source != target) {
                source.sendMessage(vanished
                        ? Component.text("Vanished " + target.getUsername(), NamedTextColor.GREEN)
                        : Component.text("Unvanished " + target.getUsername(), NamedTextColor.YELLOW));
            }
            return;
        }

        Optional<UUID> offline = store.findPlayer(args[0]);
        if (offline.isEmpty()) {
            source.sendMessage(Component.text("Player not found.", NamedTextColor.RED));
            return;
        }
        String name = store.nameOf(offline.get());
        boolean vanished = vanish.toggle(offline.get(), name);
        source.sendMessage(vanished
                ? Component.text("Vanished offline player " + name, NamedTextColor.GREEN)
                : Component.text("Unvanished offline player " + name, NamedTextColor.YELLOW));
    }

    @Override
    public boolean hasPermission(Invocation invocation) {
        return invocation.source().hasPermission(PERMISSION);
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length > 1) {
            return List.of();
        }
        String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        return proxy.getAllPlayers().stream()
                .map(Player::getUsername)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    private static void notifyTarget(Player target, boolean vanished) {
        target.sendMessage(vanished
                ? Component.text("You are now vanished.", NamedTextColor.GREEN)
                : Component.text("You are no longer vanished.", NamedTextColor.YELLOW));
    }
}

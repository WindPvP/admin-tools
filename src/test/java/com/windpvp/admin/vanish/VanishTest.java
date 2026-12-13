package com.windpvp.admin.vanish;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.retrooper.packetevents.util.Vector3d;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.proxy.InboundConnection;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.Logger;

public class VanishTest {
    private Path directory;
    private Logger logger;
    private ProxyServer proxy;
    private VanishStore store;
    private VanishManager vanish;
    private VanishManager.VisibilityHook hook;
    private Player alice;
    private Player bob;
    private final List<String> events = new ArrayList<>();

    @Before
    public void setUp() throws IOException {
        directory = Files.createTempDirectory("admintools");
        logger = mock(Logger.class);
        proxy = mock(ProxyServer.class);
        store = new VanishStore(directory, logger);
        vanish = new VanishManager(proxy, store, logger);
        hook = mock(VanishManager.VisibilityHook.class);
        vanish.setVisibilityHook(hook);
        vanish.addListener((player, vanished) -> events.add(player.getUsername() + "=" + vanished));
        alice = player("Alice");
        bob = player("Bob");
        when(proxy.getAllPlayers()).thenReturn(Arrays.asList(alice, bob));
        when(proxy.getPlayer(any(String.class))).thenReturn(Optional.empty());
        when(proxy.getPlayer(any(UUID.class))).thenReturn(Optional.empty());
        online(alice);
        online(bob);
    }

    @After
    public void tearDown() {
        store.close();
    }

    @Test
    public void vanishedPlayersAreHiddenFromEveryoneButThemselves() {
        vanish.toggle(alice.getUniqueId(), "Alice");

        assertTrue(vanish.isHiddenFrom(alice.getUniqueId(), bob.getUniqueId()));
        assertFalse(vanish.isHiddenFrom(alice.getUniqueId(), alice.getUniqueId()));
        assertFalse(vanish.isHiddenFrom(bob.getUniqueId(), alice.getUniqueId()));
    }

    @Test
    public void togglingAnOnlinePlayerUpdatesClientsAndNotifiesListeners() {
        assertTrue(vanish.toggle(alice.getUniqueId(), "Alice"));
        assertFalse(vanish.toggle(alice.getUniqueId(), "Alice"));

        verify(hook).hide(alice);
        verify(hook).show(alice);
        assertEquals(List.of("Alice=true", "Alice=false"), events);
    }

    @Test
    public void unchangedStateDoesNothing() {
        assertFalse(vanish.setVanished(alice.getUniqueId(), "Alice", false));

        verify(hook, never()).show(any());
        assertTrue(events.isEmpty());
    }

    @Test
    public void offlineTogglesOnlyChangeState() {
        UUID offline = UUID.randomUUID();

        vanish.toggle(offline, "Carol");

        assertTrue(vanish.isVanished(offline));
        verify(hook, never()).hide(any());
        assertTrue(events.isEmpty());
    }

    @Test
    public void stateAndNamesSurviveARestart() {
        UUID carol = UUID.randomUUID();
        store.rememberName(carol, "Carol");
        vanish.toggle(alice.getUniqueId(), "Alice");
        vanish.toggle(carol, "Carol");
        vanish.toggle(carol, "Carol");
        store.close();

        VanishStore reloaded = new VanishStore(directory, logger);
        reloaded.load();

        assertTrue(reloaded.isVanished(alice.getUniqueId()));
        assertFalse(reloaded.isVanished(carol));
        assertEquals(Optional.of(carol), reloaded.findPlayer("cArOl"));
        assertEquals("Carol", reloaded.nameOf(carol));
        reloaded.close();
    }

    @Test
    public void commandTogglesSelf() {
        command(alice);

        assertTrue(vanish.isVanished(alice.getUniqueId()));
        assertEquals(List.of("You are now vanished."), messages(alice));
    }

    @Test
    public void commandTogglesAnotherOnlinePlayer() {
        CommandSource console = mock(CommandSource.class);

        command(console, "bob");

        assertTrue(vanish.isVanished(bob.getUniqueId()));
        assertEquals(List.of("You are now vanished."), messages(bob));
        assertEquals(List.of("Vanished Bob"), messages(console));
    }

    @Test
    public void commandTogglesAKnownOfflinePlayer() {
        UUID carol = UUID.randomUUID();
        store.rememberName(carol, "Carol");
        CommandSource console = mock(CommandSource.class);

        command(console, "carol");

        assertTrue(vanish.isVanished(carol));
        assertEquals(List.of("Vanished offline player Carol"), messages(console));
    }

    @Test
    public void commandRejectsUnknownPlayersAndConsoleWithoutTarget() {
        CommandSource console = mock(CommandSource.class);

        command(console, "nobody");
        command(console);

        assertEquals(List.of("Player not found.", "Console must specify a player: /vanish <name>"),
                messages(console));
    }

    @Test
    public void serverListHidesVanishedPlayers() {
        vanish.toggle(alice.getUniqueId(), "Alice");
        ServerPing ping = ServerPing.builder()
                .onlinePlayers(2).maximumPlayers(100)
                .samplePlayers(new ServerPing.SamplePlayer("Alice", alice.getUniqueId()),
                        new ServerPing.SamplePlayer("Bob", bob.getUniqueId()))
                .description(Component.empty())
                .build();
        ProxyPingEvent event = new ProxyPingEvent(mock(InboundConnection.class), ping);

        new VanishListener(proxy, vanish, store).onProxyPing(event);

        ServerPing.Players players = event.getPing().getPlayers().orElseThrow();
        assertEquals(1, players.getOnline());
        assertEquals(List.of("Bob"), players.getSample().stream()
                .map(ServerPing.SamplePlayer::getName).collect(Collectors.toList()));
    }

    @Test
    public void viewerStateCountsWithheldEntities() {
        ViewerState state = new ViewerState();
        TrackedPlayer hidden = new TrackedPlayer(7, alice.getUniqueId(), new Vector3d(0, 64, 0), 0, 0, 0);
        TrackedPlayer visible = new TrackedPlayer(8, bob.getUniqueId(), new Vector3d(0, 64, 0), 0, 0, 0);
        visible.shown = true;
        state.track(hidden);
        state.track(visible);

        assertTrue(state.isWithheld(7));
        assertFalse(state.isWithheld(8));
        assertEquals(List.of(hidden), state.byUuid(alice.getUniqueId()));

        state.setShown(hidden, true);
        assertFalse(state.hasWithheld());
        state.setShown(hidden, false);
        state.untrack(7);
        assertFalse(state.hasWithheld());
        assertEquals(null, state.get(7));

        state.track(new TrackedPlayer(9, alice.getUniqueId(), new Vector3d(0, 64, 0), 0, 0, 0));
        state.clearEntities();
        assertFalse(state.hasWithheld());
        assertEquals(null, state.get(8));
    }

    private Player player(String name) {
        Player player = mock(Player.class);
        when(player.getUsername()).thenReturn(name);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        return player;
    }

    private void online(Player player) {
        when(proxy.getPlayer(player.getUniqueId())).thenReturn(Optional.of(player));
        when(proxy.getPlayer(player.getUsername().toLowerCase())).thenReturn(Optional.of(player));
    }

    private void command(CommandSource source, String... args) {
        SimpleCommand.Invocation invocation = mock(SimpleCommand.Invocation.class);
        when(invocation.source()).thenReturn(source);
        when(invocation.arguments()).thenReturn(args);
        new VanishCommand(proxy, vanish, store).execute(invocation);
    }

    private static List<String> messages(CommandSource source) {
        ArgumentCaptor<Component> captured = ArgumentCaptor.forClass(Component.class);
        verify(source, org.mockito.Mockito.atLeast(0)).sendMessage(captured.capture());
        return captured.getAllValues().stream()
                .map(PlainTextComponentSerializer.plainText()::serialize)
                .collect(Collectors.toList());
    }
}

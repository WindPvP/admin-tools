package com.windpvp.admin.vanish;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;

/**
 * Vanish state and the names of players who have joined, saved as {@code uuid name} lines in
 * the plugin's data directory. The proxy is the single source of truth, so this replaces the
 * old MySQL sync. Names are kept so staff can toggle players who are offline.
 */
public final class VanishStore {
    static final String VANISHED_FILE = "vanished.txt";
    static final String KNOWN_PLAYERS_FILE = "known-players.txt";

    private final Path directory;
    private final Logger logger;
    private final Map<UUID, String> vanished = new ConcurrentHashMap<>();
    private final Map<UUID, String> knownPlayers = new ConcurrentHashMap<>();
    // One thread keeps writes in order; each write saves the latest state.
    private final ExecutorService io = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "AdminTools-Storage");
        thread.setDaemon(true);
        return thread;
    });

    public VanishStore(Path directory, Logger logger) {
        this.directory = directory;
        this.logger = logger;
    }

    public void load() {
        read(VANISHED_FILE, vanished);
        read(KNOWN_PLAYERS_FILE, knownPlayers);
    }

    public boolean isVanished(UUID uuid) {
        return vanished.containsKey(uuid);
    }

    public int vanishedCount() {
        return vanished.size();
    }

    /** Returns whether the state changed. */
    public boolean setVanished(UUID uuid, String name, boolean vanish) {
        boolean changed = vanish
                ? vanished.put(uuid, name == null ? "" : name) == null
                : vanished.remove(uuid) != null;
        if (changed) {
            io.execute(() -> write(VANISHED_FILE, vanished));
        }
        return changed;
    }

    public void rememberName(UUID uuid, String name) {
        if (!name.equals(knownPlayers.put(uuid, name))) {
            io.execute(() -> write(KNOWN_PLAYERS_FILE, knownPlayers));
        }
    }

    /** Finds a player who has joined before by name, ignoring case. */
    public Optional<UUID> findPlayer(String name) {
        for (Map.Entry<UUID, String> entry : knownPlayers.entrySet()) {
            if (entry.getValue().equalsIgnoreCase(name)) {
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    public String nameOf(UUID uuid) {
        return knownPlayers.getOrDefault(uuid, uuid.toString());
    }

    /** Finishes pending writes. */
    public void close() {
        io.shutdown();
        try {
            if (!io.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.warn("Timed out saving vanish data");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void read(String fileName, Map<UUID, String> into) {
        Path file = directory.resolve(fileName);
        if (!Files.exists(file)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\\s+", 2);
                try {
                    into.put(UUID.fromString(parts[0]), parts.length > 1 ? parts[1] : "");
                } catch (IllegalArgumentException ex) {
                    logger.warn("Skipping invalid line in {}: {}", file, line);
                }
            }
        } catch (IOException ex) {
            logger.error("Failed to read {}", file, ex);
        }
    }

    private void write(String fileName, Map<UUID, String> source) {
        List<String> lines = new ArrayList<>();
        new TreeMap<>(source).forEach((uuid, name) -> lines.add(name.isEmpty() ? uuid.toString() : uuid + " " + name));
        Path file = directory.resolve(fileName);
        Path temp = directory.resolve(fileName + ".tmp");
        try {
            Files.createDirectories(directory);
            Files.write(temp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            logger.error("Failed to save {}", file, ex);
        }
    }
}

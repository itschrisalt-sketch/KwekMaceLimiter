package xyz.kweknation.mace;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

/** Who owns which mace. Saved to data.yml (written off the main thread). */
public final class MaceData {
    private final MaceLimiterPlugin plugin;
    private final File file;

    private final Map<UUID, UUID> licenses = new LinkedHashMap<>(); // player -> mace id
    private final Map<UUID, UUID> owners = new HashMap<>();         // mace id -> player
    private final Map<UUID, Long> since = new HashMap<>();
    private final Set<UUID> pendingNotice = new HashSet<>();
    private final Set<UUID> pendingRemoval = new HashSet<>(); // mace ids to delete when found on a joining player

    private final Object ioLock = new Object();
    private final AtomicLong saveSeq = new AtomicLong();
    private long writtenSeq = 0;

    public MaceData(MaceLimiterPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "data.yml");
    }

    public void load() {
        licenses.clear();
        owners.clear();
        since.clear();
        pendingNotice.clear();
        pendingRemoval.clear();
        if (!file.exists()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yaml.getConfigurationSection("licenses");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                try {
                    UUID player = UUID.fromString(key);
                    UUID mace = UUID.fromString(sec.getString(key + ".mace", ""));
                    licenses.put(player, mace);
                    owners.put(mace, player);
                    since.put(player, sec.getLong(key + ".since", System.currentTimeMillis()));
                } catch (IllegalArgumentException ex) {
                    plugin.getLogger().warning("Skipping invalid entry in data.yml: " + key);
                }
            }
        }
        for (String s : yaml.getStringList("remove-on-join")) {
            try {
                pendingRemoval.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
                // skip bad entry
            }
        }
        for (String s : yaml.getStringList("pending")) {
            try {
                pendingNotice.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
                // skip bad entry
            }
        }
    }

    // ------------------------------------------------------------------ queries

    public UUID licenseOf(UUID player) {
        return licenses.get(player);
    }

    public UUID ownerOf(UUID mace) {
        return owners.get(mace);
    }

    public long since(UUID player) {
        Long s = since.get(player);
        return s == null ? System.currentTimeMillis() : s;
    }

    public Map<UUID, UUID> licenses() {
        return Collections.unmodifiableMap(licenses);
    }

    // ------------------------------------------------------------------ changes

    public void register(UUID player, UUID mace) {
        UUID old = licenses.put(player, mace);
        if (old != null && !old.equals(mace)) owners.remove(old);
        UUID previousOwner = owners.put(mace, player);
        if (previousOwner != null && !previousOwner.equals(player)) licenses.remove(previousOwner);
        since.put(player, System.currentTimeMillis());
        pendingNotice.remove(player);
        save();
    }

    /** Frees the player's licence so they can craft a mace again. Returns the freed mace id (or null). */
    public UUID release(UUID player) {
        UUID mace = licenses.remove(player);
        if (mace != null) {
            owners.remove(mace);
            since.remove(player);
            save();
        }
        return mace;
    }

    /** Frees every licence. Returns how many players had one. */
    public int clearAll() {
        int n = licenses.size();
        licenses.clear();
        owners.clear();
        since.clear();
        save();
        return n;
    }

    public void addPendingRemoval(UUID mace) {
        if (pendingRemoval.add(mace)) save();
    }

    public void removePendingRemoval(UUID mace) {
        if (pendingRemoval.remove(mace)) save();
    }

    public Set<UUID> pendingRemovals() {
        return Collections.unmodifiableSet(pendingRemoval);
    }

    public void addPending(UUID player) {
        if (pendingNotice.add(player)) save();
    }

    public boolean takePending(UUID player) {
        boolean had = pendingNotice.remove(player);
        if (had) save();
        return had;
    }

    // ------------------------------------------------------------------ saving

    private String snapshot() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<UUID, UUID> e : licenses.entrySet()) {
            String base = "licenses." + e.getKey();
            yaml.set(base + ".mace", e.getValue().toString());
            yaml.set(base + ".since", since(e.getKey()));
        }
        List<String> pending = new ArrayList<>();
        for (UUID u : pendingNotice) pending.add(u.toString());
        yaml.set("pending", pending);
        List<String> removals = new ArrayList<>();
        for (UUID u : pendingRemoval) removals.add(u.toString());
        yaml.set("remove-on-join", removals);
        return yaml.saveToString();
    }

    public void save() {
        final String data = snapshot();
        final long seq = saveSeq.incrementAndGet();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> write(seq, data));
    }

    public void saveNow() {
        write(saveSeq.incrementAndGet(), snapshot());
    }

    private void write(long seq, String data) {
        synchronized (ioLock) {
            if (seq < writtenSeq) return;
            try {
                plugin.getDataFolder().mkdirs();
                File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
                Files.writeString(tmp.toPath(), data, StandardCharsets.UTF_8);
                try {
                    Files.move(tmp.toPath(), file.toPath(),
                            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicFailed) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                writtenSeq = seq;
            } catch (IOException ex) {
                plugin.getLogger().log(Level.SEVERE, "Could not save data.yml", ex);
            }
        }
    }
}

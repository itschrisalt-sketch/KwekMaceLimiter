package xyz.kweknation.mace;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** All the "one mace per player" rules live here. */
public final class MaceService {

    public enum Verdict { OWN, ADOPT, TRANSFER, DENY }

    /** Where a mace was found: kind is "inventory", "ender" or "ground". */
    public record Found(String kind, String detail) {}

    private final MaceLimiterPlugin plugin;
    private final MaceData data;
    private final NamespacedKey key;
    private final NamespacedKey kitKey;
    private final Map<UUID, Long> lastDeny = new HashMap<>();
    private final List<Pattern> worldPatterns = new ArrayList<>();
    private boolean worldWhitelist = false;

    public MaceService(MaceLimiterPlugin plugin, MaceData data) {
        this.plugin = plugin;
        this.data = data;
        this.key = new NamespacedKey(plugin, "mace_id");
        this.kitKey = new NamespacedKey(plugin, "mace_kit");
        reloadWorldRules();
    }

    // ------------------------------------------------------------------ per-world switch

    /** Re-reads worlds.mode / worlds.list from the config. Supports * wildcards, e.g. "duels_*". */
    public void reloadWorldRules() {
        worldPatterns.clear();
        for (String glob : plugin.getConfig().getStringList("worlds.list")) {
            if (glob == null || glob.isBlank()) continue;
            String[] parts = glob.trim().split("\\*", -1);
            StringBuilder regex = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) regex.append(".*");
                if (!parts[i].isEmpty()) regex.append(Pattern.quote(parts[i]));
            }
            worldPatterns.add(Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE));
        }
        worldWhitelist = "whitelist".equalsIgnoreCase(plugin.getConfig().getString("worlds.mode", "blacklist"));
    }

    /** Is the one-mace limit switched ON in this world? (Duel worlds etc. can be turned off in the config.) */
    public boolean active(World world) {
        if (world == null) return true;
        boolean listed = false;
        for (Pattern pattern : worldPatterns) {
            if (pattern.matcher(world.getName()).matches()) {
                listed = true;
                break;
            }
        }
        return worldWhitelist ? listed : !listed;
    }

    private Messages msgs() {
        return plugin.messages();
    }

    // ------------------------------------------------------------------ item helpers

    public boolean isMace(ItemStack item) {
        return item != null && item.getType() == Material.MACE;
    }

    public UUID idOf(ItemStack item) {
        if (!isMace(item)) return null;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        String s = meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (s == null) return null;
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static Component noItalic(Component c) {
        return c.decoration(TextDecoration.ITALIC, false);
    }

    /** Returns a copy of the mace carrying the given id (and the little lore line). */
    public ItemStack tag(ItemStack item, UUID id) {
        ItemStack out = item.clone();
        ItemMeta meta = out.getItemMeta();
        if (meta == null) return out;
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, id.toString());
        if (plugin.getConfig().getBoolean("settings.tag-lore", true)) {
            List<Component> existing = meta.lore();
            List<Component> lore = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
            Component line = noItalic(msgs().plain("item-lore"));
            if (!lore.contains(line)) lore.add(line);
            meta.lore(lore);
        }
        out.setItemMeta(meta);
        return out;
    }

    /** A mace carried out of a disabled world (duel kit...) and kept: never linked, never counted. */
    public boolean isKit(ItemStack item) {
        if (!isMace(item)) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(kitKey, PersistentDataType.BYTE);
    }

    private ItemStack markKit(ItemStack item) {
        ItemStack out = item.clone();
        ItemMeta meta = out.getItemMeta();
        if (meta == null) return out;
        meta.getPersistentDataContainer().set(kitKey, PersistentDataType.BYTE, (byte) 1);
        out.setItemMeta(meta);
        return out;
    }

    /**
     * Called right after a player moves from a disabled world into a normal one.
     * Maces without an owner (duel kits, maces made/given inside the disabled world) must never get linked,
     * so they are removed (worlds.carry-out: remove) or marked as "kit" and ignored (carry-out: keep).
     */
    public void leaveDisabledWorld(Player p) {
        if (bypass(p)) return;
        boolean keep = "keep".equalsIgnoreCase(plugin.getConfig().getString("worlds.carry-out", "remove"));
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        int count = 0;
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (!isMace(it) || idOf(it) != null || isKit(it)) continue;
            if (keep) inv.setItem(i, markKit(it));
            else inv.setItem(i, null);
            count++;
        }
        if (count > 0) {
            msgs().send(p, keep ? "carry-out-kept" : "carry-out-removed", "count", String.valueOf(count));
        }
    }

    public ItemStack blockedIcon() {
        ItemStack it = new ItemStack(Material.BARRIER);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(noItalic(msgs().plain("craft-blocked-icon")));
        List<Component> lore = new ArrayList<>();
        for (Component c : msgs().list("craft-blocked-lore")) lore.add(noItalic(c));
        meta.lore(lore);
        it.setItemMeta(meta);
        return it;
    }

    // ------------------------------------------------------------------ rules

    public boolean bypass(Player p) {
        return p.hasPermission("macelimiter.bypass");
    }

    public boolean canCraft(Player p) {
        return bypass(p) || data.licenseOf(p.getUniqueId()) == null;
    }

    public UUID ownerOf(UUID maceId) {
        return data.ownerOf(maceId);
    }

    /** What would happen if this player got hold of this mace? */
    public Verdict judge(Player p, ItemStack item) {
        if (isKit(item)) return Verdict.OWN;
        UUID id = idOf(item);
        UUID license = data.licenseOf(p.getUniqueId());
        if (license != null) {
            return (id != null && id.equals(license)) ? Verdict.OWN : Verdict.DENY;
        }
        UUID owner = id == null ? null : data.ownerOf(id);
        if (owner == null) return Verdict.ADOPT;
        if (owner.equals(p.getUniqueId())) return Verdict.OWN;
        return plugin.getConfig().getBoolean("settings.allow-take-from-others", true)
                ? Verdict.TRANSFER : Verdict.DENY;
    }

    /** Throttled "you can't do that" action-bar message. */
    public void deny(Player p, String messageKey) {
        long now = System.currentTimeMillis();
        Long last = lastDeny.get(p.getUniqueId());
        if (last != null && now - last < 1500) return;
        lastDeny.put(p.getUniqueId(), now);
        p.sendActionBar(msgs().plain(messageKey));
        play(p, "entity.villager.no", 0.8f, 1f);
    }

    public void forget(UUID id) {
        lastDeny.remove(id);
    }

    public void play(Player p, String sound, float volume, float pitch) {
        if (p == null || !p.isOnline()) return;
        p.playSound(Sound.sound(Key.key(sound), Sound.Source.MASTER, volume, pitch));
    }

    // ------------------------------------------------------------------ enforcing

    public void sweepAll() {
        for (Player p : Bukkit.getOnlinePlayers()) enforce(p);
    }

    /** Makes sure the player carries at most one mace, and that it is the one they own. */
    public void enforce(Player p) {
        if (!p.isOnline() || bypass(p) || !active(p.getWorld())) return;
        PlayerInventory inv = p.getInventory();
        UUID pid = p.getUniqueId();
        ItemStack[] contents = inv.getContents();
        UUID license = data.licenseOf(pid);
        int kept = -1;

        if (license != null) {
            for (int i = 0; i < contents.length; i++) {
                if (isMace(contents[i]) && license.equals(idOf(contents[i]))) {
                    kept = i;
                    break;
                }
            }
        } else {
            for (int i = 0; i < contents.length; i++) {
                ItemStack it = contents[i];
                if (!isMace(it) || isKit(it)) continue;
                Verdict v = judge(p, it);
                if (v == Verdict.ADOPT) {
                    adopt(p, i, it);
                    kept = i;
                    break;
                }
                if (v == Verdict.TRANSFER && !isDuplicate(it)) {
                    takeOver(p, it);
                    kept = i;
                    break;
                }
            }
        }

        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (i == kept || !isMace(it) || isKit(it)) continue;
            handleExcess(p, i, it);
        }
    }

    private void adopt(Player p, int slot, ItemStack item) {
        UUID id = idOf(item);
        if (id == null) id = UUID.randomUUID();
        p.getInventory().setItem(slot, tag(item, id));
        data.register(p.getUniqueId(), id);
        msgs().send(p, "mace-bound");
        play(p, "block.anvil.use", 0.6f, 1.4f);
        plugin.getLogger().info(p.getName() + " now owns mace " + id);
    }

    private void takeOver(Player p, ItemStack item) {
        UUID id = idOf(item);
        if (id == null) return;
        UUID previous = data.ownerOf(id);
        String previousName = previous == null ? "Unknown" : nameOf(previous);
        if (previous != null) {
            data.release(previous);
            Player prevOnline = Bukkit.getPlayer(previous);
            if (prevOnline != null) {
                msgs().send(prevOnline, "mace-taken", "player", p.getName());
                play(prevOnline, "block.note_block.bass", 1f, 0.7f);
            } else {
                data.addPending(previous);
            }
        }
        data.register(p.getUniqueId(), id);
        msgs().send(p, "mace-taken-over", "owner", previousName);
        play(p, "block.anvil.use", 0.6f, 1.4f);
        plugin.getLogger().info(p.getName() + " took over mace " + id + " from " + previousName);
    }

    /** True if the mace's registered owner is online and still holds it (so this copy is a dupe). */
    private boolean isDuplicate(ItemStack item) {
        UUID id = idOf(item);
        if (id == null) return false;
        UUID owner = data.ownerOf(id);
        if (owner == null) return false;
        Player op = Bukkit.getPlayer(owner);
        return op != null && holds(op, id);
    }

    private void handleExcess(Player p, int slot, ItemStack item) {
        UUID id = idOf(item);
        UUID owner = id == null ? null : data.ownerOf(id);
        boolean duplicate = owner != null && (owner.equals(p.getUniqueId()) || isDuplicate(item));
        p.getInventory().setItem(slot, null);
        if (duplicate) {
            msgs().send(p, "duplicate-removed");
            play(p, "entity.item.break", 0.8f, 1f);
            plugin.getLogger().warning("Removed a duplicate mace (" + id + ") from " + p.getName());
        } else {
            Item dropped = p.getWorld().dropItemNaturally(p.getLocation(), item);
            dropped.setPickupDelay(40);
            msgs().send(p, "excess-dropped");
            play(p, "entity.villager.no", 0.8f, 1f);
        }
    }

    // ------------------------------------------------------------------ admin link / unlink

    /** Makes this mace the target's one and only mace. Any previous owner of it gets their licence back. */
    public void bindTo(Player target, UUID maceId, String byName) {
        UUID previous = data.ownerOf(maceId);
        if (previous != null && !previous.equals(target.getUniqueId())) {
            data.release(previous);
            Player prevOnline = Bukkit.getPlayer(previous);
            if (prevOnline != null) {
                msgs().send(prevOnline, "mace-taken", "player", byName);
                play(prevOnline, "block.note_block.bass", 1f, 0.7f);
            } else {
                data.addPending(previous);
            }
        }
        data.register(target.getUniqueId(), maceId);
        plugin.getLogger().info(byName + " linked mace " + maceId + " to " + target.getName());
    }

    /** Deletes maces that were unlinked with "/mace unlink all" while their owner was offline. */
    public void applyPendingRemovals(Player p) {
        for (UUID id : new ArrayList<>(data.pendingRemovals())) {
            if (removeMace(p, id) != null) data.removePendingRemoval(id);
        }
    }

    /** Removes every copy of this mace from the player's inventory and ender chest. Returns one copy (or null). */
    public ItemStack removeMace(Player p, UUID maceId) {
        ItemStack found = null;
        ItemStack[] inv = p.getInventory().getContents();
        for (int i = 0; i < inv.length; i++) {
            if (isMace(inv[i]) && maceId.equals(idOf(inv[i]))) {
                if (found == null) found = inv[i].clone();
                p.getInventory().setItem(i, null);
            }
        }
        ItemStack[] ender = p.getEnderChest().getContents();
        for (int i = 0; i < ender.length; i++) {
            if (isMace(ender[i]) && maceId.equals(idOf(ender[i]))) {
                if (found == null) found = ender[i].clone();
                p.getEnderChest().setItem(i, null);
            }
        }
        return found;
    }

    // ------------------------------------------------------------------ finding maces

    private boolean containsId(ItemStack[] items, UUID id) {
        for (ItemStack it : items) {
            if (isMace(it) && id.equals(idOf(it))) return true;
        }
        return false;
    }

    public boolean holds(Player p, UUID id) {
        return containsId(p.getInventory().getContents(), id)
                || containsId(p.getEnderChest().getContents(), id)
                || id.equals(idOf(p.getItemOnCursor()));
    }

    /** Looks for the mace in online players' inventories / ender chests and on the ground. */
    public Found findMace(UUID id) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (containsId(p.getInventory().getContents(), id) || id.equals(idOf(p.getItemOnCursor()))) {
                return new Found("inventory", p.getName());
            }
            if (containsId(p.getEnderChest().getContents(), id)) {
                return new Found("ender", p.getName());
            }
        }
        for (World w : Bukkit.getWorlds()) {
            for (Item it : w.getEntitiesByClass(Item.class)) {
                if (id.equals(idOf(it.getItemStack()))) {
                    Location l = it.getLocation();
                    return new Found("ground", w.getName() + " " + l.getBlockX() + " "
                            + l.getBlockY() + " " + l.getBlockZ());
                }
            }
        }
        return null;
    }

    public String whereText(UUID id) {
        Found f = findMace(id);
        if (f == null) return msgs().raw("where-unknown");
        String tmpl = switch (f.kind()) {
            case "inventory" -> msgs().raw("where-inventory");
            case "ender" -> msgs().raw("where-ender");
            default -> msgs().raw("where-ground");
        };
        return tmpl.replace("{detail}", f.detail());
    }

    // ------------------------------------------------------------------ losing a mace

    public String nameOf(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "Unknown" : n;
    }

    /** Called when a mace item disappeared: double-check it is really gone before freeing the owner. */
    public void verifyAndRelease(UUID maceId, String causeKey) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (data.ownerOf(maceId) != null && findMace(maceId) == null) {
                release(maceId, causeKey);
            }
        }, 5L);
    }

    /** The mace is gone for good: the owner may craft a new one. */
    public void release(UUID maceId, String causeKey) {
        UUID owner = data.ownerOf(maceId);
        if (owner == null) return;
        data.release(owner);

        String cause = msgs().rawOr("cause-" + causeKey.toLowerCase(Locale.ROOT), "cause-other");
        String ownerName = nameOf(owner);
        Player online = Bukkit.getPlayer(owner);
        if (online != null) {
            msgs().send(online, "mace-lost", "cause", cause);
            play(online, "block.note_block.pling", 1f, 1.2f);
        } else {
            data.addPending(owner);
        }

        plugin.getLogger().info(ownerName + "'s mace " + maceId + " was destroyed (" + causeKey + ")");
        if (plugin.getConfig().getBoolean("settings.staff-alerts", true)) {
            Component alert = msgs().msg("staff-alert", "player", ownerName, "cause", cause);
            for (Player staff : Bukkit.getOnlinePlayers()) {
                if (staff.hasPermission("macelimiter.alerts") && !staff.equals(online)) {
                    staff.sendMessage(alert);
                }
            }
        }
    }
}

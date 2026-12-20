package xyz.kweknation.mace;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class MaceCommand implements CommandExecutor, TabCompleter {
    private final MaceLimiterPlugin plugin;
    private final MaceService service;
    private final MaceData data;

    public MaceCommand(MaceLimiterPlugin plugin, MaceService service, MaceData data) {
        this.plugin = plugin;
        this.service = service;
        this.data = data;
    }

    private Messages m() {
        return plugin.messages();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("macelimiter.use")) {
            m().send(sender, "no-permission");
            return true;
        }
        String sub = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "info" -> info(sender);
            case "check" -> check(sender, args);
            case "reset" -> reset(sender, args);
            case "give" -> give(sender, args);
            case "link" -> link(sender, args);
            case "unlink" -> unlink(sender, args);
            case "world", "worlds" -> world(sender, args);
            case "list" -> list(sender);
            case "reload" -> reload(sender);
            default -> help(sender);
        }
        return true;
    }

    private boolean admin(CommandSender sender) {
        if (sender.hasPermission("macelimiter.admin")) return true;
        m().send(sender, "no-permission");
        return false;
    }

    private OfflinePlayer resolve(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        OfflinePlayer off = Bukkit.getOfflinePlayerIfCached(name);
        if (off != null && off.hasPlayedBefore()) return off;
        return null;
    }

    private void help(CommandSender sender) {
        m().sendList(sender, "help");
        if (sender.hasPermission("macelimiter.admin")) m().sendList(sender, "help-admin");
    }

    private void info(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            m().send(sender, "players-only");
            return;
        }
        if (service.bypass(p)) {
            m().send(sender, "info-bypass");
            return;
        }
        if (!service.active(p.getWorld())) {
            m().send(sender, "info-world-off");
        }
        UUID license = data.licenseOf(p.getUniqueId());
        if (license == null) {
            m().sendList(sender, "info-none", "yes", m().raw("word-yes"));
        } else {
            m().sendList(sender, "info-has",
                    "since", TimeUtil.ago(data.since(p.getUniqueId())),
                    "where", service.whereText(license));
        }
    }

    private void check(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (args.length < 2) {
            m().send(sender, "usage");
            return;
        }
        OfflinePlayer target = resolve(args[1]);
        if (target == null) {
            m().send(sender, "player-not-found", "player", args[1]);
            return;
        }
        UUID license = data.licenseOf(target.getUniqueId());
        String name = service.nameOf(target.getUniqueId());
        if (license == null) {
            m().sendList(sender, "check-none", "player", name);
        } else {
            m().sendList(sender, "check-has", "player", name,
                    "since", TimeUtil.ago(data.since(target.getUniqueId())),
                    "where", service.whereText(license));
        }
    }

    private void reset(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (args.length < 2) {
            m().send(sender, "usage");
            return;
        }
        if (args[1].equalsIgnoreCase("all")) {
            if (args.length < 3 || !args[2].equalsIgnoreCase("confirm")) {
                m().send(sender, "reset-all-confirm");
                return;
            }
            int n = data.clearAll();
            m().send(sender, "reset-all-done", "count", String.valueOf(n));
            return;
        }
        OfflinePlayer target = resolve(args[1]);
        if (target == null) {
            m().send(sender, "player-not-found", "player", args[1]);
            return;
        }
        String name = service.nameOf(target.getUniqueId());
        UUID freed = data.release(target.getUniqueId());
        if (freed == null) {
            m().send(sender, "reset-none", "player", name);
            return;
        }
        m().send(sender, "reset-done", "player", name);
        Player online = target.getPlayer();
        if (online != null) {
            m().send(online, "reset-notice");
            service.play(online, "block.note_block.pling", 1f, 1.2f);
        } else {
            data.addPending(target.getUniqueId());
        }
    }

    private void give(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (args.length < 2) {
            m().send(sender, "usage");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            m().send(sender, "player-not-found", "player", args[1]);
            return;
        }
        if (data.licenseOf(target.getUniqueId()) != null) {
            m().send(sender, "give-has", "player", target.getName());
            return;
        }
        UUID id = UUID.randomUUID();
        ItemStack mace = service.tag(new ItemStack(Material.MACE), id);
        data.register(target.getUniqueId(), id);
        Map<Integer, ItemStack> left = target.getInventory().addItem(mace);
        for (ItemStack extra : left.values()) {
            target.getWorld().dropItemNaturally(target.getLocation(), extra);
        }
        m().send(sender, "give-done", "player", target.getName());
        m().send(target, "mace-bound");
        service.play(target, "block.anvil.use", 0.6f, 1.4f);
    }

    /** /mace link <player> [force] - bind the mace in your hand to a player and hand it to them. */
    private void link(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (!(sender instanceof Player admin)) {
            m().send(sender, "players-only");
            return;
        }
        if (args.length < 2) {
            m().send(sender, "usage");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            m().send(sender, "player-not-found", "player", args[1]);
            return;
        }
        ItemStack hand = admin.getInventory().getItemInMainHand();
        if (!service.isMace(hand)) {
            m().send(sender, "link-need-mace");
            return;
        }
        boolean force = args.length >= 3 && args[2].equalsIgnoreCase("force");
        if (data.licenseOf(target.getUniqueId()) != null && !force) {
            m().send(sender, "link-has", "player", target.getName());
            return;
        }

        UUID id = service.idOf(hand);
        if (id == null) id = UUID.randomUUID();
        ItemStack tagged = service.tag(hand, id);

        admin.getInventory().setItemInMainHand(null);
        service.bindTo(target, id, admin.getName());
        Map<Integer, ItemStack> left = target.getInventory().addItem(tagged);
        for (ItemStack extra : left.values()) {
            target.getWorld().dropItemNaturally(target.getLocation(), extra);
        }

        m().send(sender, "link-done", "player", target.getName());
        if (!target.equals(admin)) {
            m().send(target, "link-notice", "admin", admin.getName());
        }
        service.play(target, "block.anvil.use", 0.6f, 1.4f);
    }

    /** /mace unlink all confirm - frees everyone's licence and deletes the linked maces. */
    private void unlinkAll(CommandSender sender) {
        Map<UUID, UUID> snapshot = new LinkedHashMap<>(data.licenses());
        int removed = 0;
        int offline = 0;
        for (Map.Entry<UUID, UUID> e : snapshot.entrySet()) {
            Player online = Bukkit.getPlayer(e.getKey());
            if (online != null) {
                if (service.removeMace(online, e.getValue()) != null) removed++;
                m().send(online, "unlink-notice");
                service.play(online, "block.note_block.bass", 1f, 0.7f);
            } else {
                data.addPendingRemoval(e.getValue());
                data.addPending(e.getKey());
                offline++;
            }
        }
        data.clearAll();
        plugin.getLogger().info(sender.getName() + " unlinked every mace (" + snapshot.size() + " players)");
        m().send(sender, "unlink-all-done", "count", String.valueOf(snapshot.size()),
                "removed", String.valueOf(removed), "offline", String.valueOf(offline));
    }

    /** /mace unlink <player> - free the player's licence and take their mace back. */
    private void unlink(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (args.length < 2) {
            m().send(sender, "usage");
            return;
        }
        if (args[1].equalsIgnoreCase("all")) {
            if (args.length < 3 || !args[2].equalsIgnoreCase("confirm")) {
                m().send(sender, "unlink-all-confirm");
                return;
            }
            unlinkAll(sender);
            return;
        }
        OfflinePlayer target = resolve(args[1]);
        if (target == null) {
            m().send(sender, "player-not-found", "player", args[1]);
            return;
        }
        String name = service.nameOf(target.getUniqueId());
        UUID freed = data.release(target.getUniqueId());
        if (freed == null) {
            m().send(sender, "unlink-none", "player", name);
            return;
        }

        Player online = target.getPlayer();
        ItemStack taken = online == null ? null : service.removeMace(online, freed);
        if (taken != null) {
            if (sender instanceof Player sp) {
                Map<Integer, ItemStack> left = sp.getInventory().addItem(taken);
                for (ItemStack extra : left.values()) {
                    sp.getWorld().dropItemNaturally(sp.getLocation(), extra);
                }
                m().send(sender, "unlink-took", "player", name);
            } else {
                m().send(sender, "unlink-deleted", "player", name);
            }
        } else {
            m().send(sender, "unlink-notheld", "player", name);
        }

        if (online != null) {
            m().send(online, "unlink-notice");
            service.play(online, "block.note_block.bass", 1f, 0.7f);
        } else {
            data.addPending(target.getUniqueId());
        }
    }

    // ------------------------------------------------------------------ /mace world ...

    /** /mace world [status|list|add [pattern]|remove [pattern]|mode <blacklist|whitelist>] */
    private void world(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        String action = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "status";
        switch (action) {
            case "list" -> worldList(sender);
            case "add" -> worldAdd(sender, args);
            case "remove" -> worldRemove(sender, args);
            case "mode" -> worldMode(sender, args);
            default -> {
                if (sender instanceof Player p) {
                    boolean on = service.active(p.getWorld());
                    m().sendList(sender, "world-status", "world", p.getWorld().getName(),
                            "state", m().raw(on ? "state-on" : "state-off"));
                }
                worldList(sender);
            }
        }
    }

    private void worldList(CommandSender sender) {
        List<String> list = plugin.getConfig().getStringList("worlds.list");
        String mode = plugin.getConfig().getString("worlds.mode", "blacklist").toLowerCase(Locale.ROOT);
        m().sendList(sender, "world-list-header", "mode", mode);
        if (list.isEmpty()) {
            m().sendList(sender, "world-list-empty");
        } else {
            for (String entry : list) m().sendList(sender, "world-list-line", "pattern", entry);
        }
    }

    /** The world name / pattern given, or the world the sender is standing in. */
    private String patternArg(CommandSender sender, String[] args) {
        if (args.length >= 3) return args[2];
        if (sender instanceof Player p) return p.getWorld().getName();
        return null;
    }

    private void worldAdd(CommandSender sender, String[] args) {
        String pattern = patternArg(sender, args);
        if (pattern == null) {
            m().send(sender, "usage");
            return;
        }
        List<String> list = new ArrayList<>(plugin.getConfig().getStringList("worlds.list"));
        for (String existing : list) {
            if (existing.equalsIgnoreCase(pattern)) {
                m().send(sender, "world-exists", "pattern", pattern);
                return;
            }
        }
        list.add(pattern);
        plugin.getConfig().set("worlds.list", list);
        plugin.saveConfig();
        service.reloadWorldRules();
        m().send(sender, "world-added", "pattern", pattern);
    }

    private void worldRemove(CommandSender sender, String[] args) {
        String pattern = patternArg(sender, args);
        if (pattern == null) {
            m().send(sender, "usage");
            return;
        }
        List<String> list = new ArrayList<>(plugin.getConfig().getStringList("worlds.list"));
        boolean removed = list.removeIf(existing -> existing.equalsIgnoreCase(pattern));
        if (!removed) {
            m().send(sender, "world-missing", "pattern", pattern);
            return;
        }
        plugin.getConfig().set("worlds.list", list);
        plugin.saveConfig();
        service.reloadWorldRules();
        m().send(sender, "world-removed", "pattern", pattern);
    }

    private void worldMode(CommandSender sender, String[] args) {
        String mode = args.length >= 3 ? args[2].toLowerCase(Locale.ROOT) : "";
        if (!mode.equals("blacklist") && !mode.equals("whitelist")) {
            m().send(sender, "usage");
            return;
        }
        plugin.getConfig().set("worlds.mode", mode);
        plugin.saveConfig();
        service.reloadWorldRules();
        m().send(sender, "world-mode-set", "mode", mode);
    }

    private void list(CommandSender sender) {
        if (!admin(sender)) return;
        Map<UUID, UUID> all = data.licenses();
        m().sendList(sender, "list-header", "count", String.valueOf(all.size()));
        int shown = 0;
        for (Map.Entry<UUID, UUID> e : all.entrySet()) {
            if (shown++ >= 15) {
                m().sendList(sender, "list-more", "count", String.valueOf(all.size() - 15));
                break;
            }
            m().sendList(sender, "list-line",
                    "player", service.nameOf(e.getKey()),
                    "since", TimeUtil.ago(data.since(e.getKey())),
                    "where", service.whereText(e.getValue()));
        }
    }

    private void reload(CommandSender sender) {
        if (!admin(sender)) return;
        plugin.reloadAll();
        m().send(sender, "reloaded");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!sender.hasPermission("macelimiter.use")) return out;
        boolean admin = sender.hasPermission("macelimiter.admin");
        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("info", "help"));
            if (admin) options.addAll(List.of("check", "reset", "give", "link", "unlink", "world", "list", "reload"));
            String prefix = args[0].toLowerCase(Locale.ROOT);
            for (String o : options) if (o.startsWith(prefix)) out.add(o);
        } else if (args.length == 2 && admin) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("world") || sub.equals("worlds")) {
                for (String o : List.of("status", "list", "add", "remove", "mode")) {
                    if (o.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(o);
                }
            } else if (sub.equals("check") || sub.equals("reset") || sub.equals("give")
                    || sub.equals("link") || sub.equals("unlink")) {
                String prefix = args[1].toLowerCase(Locale.ROOT);
                if ((sub.equals("reset") || sub.equals("unlink")) && "all".startsWith(prefix)) out.add("all");
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) out.add(p.getName());
                }
            }
        }
        else if (args.length == 3 && admin && args[0].equalsIgnoreCase("link")
                && "force".startsWith(args[2].toLowerCase(Locale.ROOT))) {
            out.add("force");
        } else if (args.length == 3 && admin
                && (args[0].equalsIgnoreCase("world") || args[0].equalsIgnoreCase("worlds"))) {
            String act = args[1].toLowerCase(Locale.ROOT);
            String prefix = args[2].toLowerCase(Locale.ROOT);
            List<String> options = new ArrayList<>();
            if (act.equals("add")) {
                for (World w : Bukkit.getWorlds()) options.add(w.getName());
            } else if (act.equals("remove")) {
                options.addAll(plugin.getConfig().getStringList("worlds.list"));
            } else if (act.equals("mode")) {
                options.addAll(List.of("blacklist", "whitelist"));
            }
            for (String o : options) if (o.toLowerCase(Locale.ROOT).startsWith(prefix)) out.add(o);
        } else if (args.length == 3 && admin && args[1].equalsIgnoreCase("all")
                && (args[0].equalsIgnoreCase("reset") || args[0].equalsIgnoreCase("unlink"))
                && "confirm".startsWith(args[2].toLowerCase(Locale.ROOT))) {
            out.add("confirm");
        }
        return out;
    }
}

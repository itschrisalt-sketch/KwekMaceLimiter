package xyz.kweknation.mace;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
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

    /** /mace unlink <player> - free the player's licence and take their mace back. */
    private void unlink(CommandSender sender, String[] args) {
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
            if (admin) options.addAll(List.of("check", "reset", "give", "link", "unlink", "list", "reload"));
            String prefix = args[0].toLowerCase(Locale.ROOT);
            for (String o : options) if (o.startsWith(prefix)) out.add(o);
        } else if (args.length == 2 && admin) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("check") || sub.equals("reset") || sub.equals("give")
                    || sub.equals("link") || sub.equals("unlink")) {
                String prefix = args[1].toLowerCase(Locale.ROOT);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) out.add(p.getName());
                }
            }
        }
        else if (args.length == 3 && admin && args[0].equalsIgnoreCase("link")
                && "force".startsWith(args[2].toLowerCase(Locale.ROOT))) {
            out.add("force");
        }
        return out;
    }
}

package xyz.kweknation.mace;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerItemBreakEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class MaceListener implements Listener {
    /** Removal causes that do NOT mean the mace was destroyed. */
    private static final Set<String> NOT_DESTROYED = Set.of("PICKUP", "UNLOAD", "PLAYER_QUIT", "ENTER_BLOCK", "MERGE");

    private final MaceLimiterPlugin plugin;
    private final MaceService service;
    private final MaceData data;

    public MaceListener(MaceLimiterPlugin plugin, MaceService service, MaceData data) {
        this.plugin = plugin;
        this.service = service;
        this.data = data;
    }

    private static Player firstPlayer(List<? extends org.bukkit.entity.HumanEntity> viewers) {
        for (org.bukkit.entity.HumanEntity h : viewers) {
            if (h instanceof Player p) return p;
        }
        return null;
    }

    private void enforceNextTick(Player p) {
        Bukkit.getScheduler().runTask(plugin, () -> service.enforce(p));
    }

    // ------------------------------------------------------------------ crafting

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepare(PrepareItemCraftEvent event) {
        Recipe recipe = event.getRecipe();
        if (recipe == null || recipe.getResult().getType() != Material.MACE) return;
        Player p = firstPlayer(event.getViewers());
        if (p == null || service.bypass(p) || !service.active(p.getWorld())) return;

        if (service.canCraft(p)) {
            ItemStack result = event.getInventory().getResult();
            if (result != null && result.getType() == Material.MACE) {
                event.getInventory().setResult(service.tag(result, UUID.randomUUID()));
            }
        } else {
            event.getInventory().setResult(service.blockedIcon());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCraft(CraftItemEvent event) {
        if (event.getRecipe().getResult().getType() != Material.MACE) return;
        if (!(event.getWhoClicked() instanceof Player p) || service.bypass(p) || !service.active(p.getWorld())) return;

        if (!service.canCraft(p)) {
            event.setCancelled(true);
            plugin.messages().send(p, "craft-blocked");
            service.play(p, "entity.villager.no", 0.8f, 1f);
            return;
        }
        if (event.isShiftClick()) {
            event.setCancelled(true);
            plugin.messages().send(p, "craft-shift");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraftDone(CraftItemEvent event) {
        if (event.getRecipe().getResult().getType() != Material.MACE) return;
        if (!(event.getWhoClicked() instanceof Player p) || service.bypass(p) || !service.active(p.getWorld())) return;

        UUID id = service.idOf(event.getCurrentItem());
        if (id != null && data.licenseOf(p.getUniqueId()) == null && service.ownerOf(id) == null) {
            data.register(p.getUniqueId(), id);
            plugin.messages().send(p, "mace-bound");
            service.play(p, "block.anvil.use", 0.6f, 1.4f);
        }
        enforceNextTick(p); // safety net: adopts it if the id was missing
    }

    // ------------------------------------------------------------------ picking up / moving

    @EventHandler(priority = EventPriority.HIGH)
    public void onPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player p) || service.bypass(p) || !service.active(p.getWorld())) return;
        ItemStack stack = event.getItem().getItemStack();
        if (!service.isMace(stack)) return;

        if (service.judge(p, stack) == MaceService.Verdict.DENY) {
            event.setCancelled(true);
            service.deny(p, "pickup-blocked");
        } else {
            enforceNextTick(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player p) || service.bypass(p) || !service.active(p.getWorld())) return;
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();

        boolean external = event.getClickedInventory() != null
                && event.getClickedInventory().getType() != InventoryType.PLAYER;
        if (external && service.isMace(current)
                && service.judge(p, current) == MaceService.Verdict.DENY) {
            event.setCancelled(true);
            service.deny(p, "take-blocked");
            return;
        }
        if (service.isMace(current) || service.isMace(cursor) || event.getClick() == ClickType.NUMBER_KEY) {
            enforceNextTick(p);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player p) enforceNextTick(p);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            service.applyPendingRemovals(p);
            service.enforce(p);
            if (data.takePending(p.getUniqueId())) {
                plugin.messages().send(p, "mace-lost-join");
                service.play(p, "block.note_block.pling", 1f, 1.2f);
            }
        }, 20L);
    }

    /** Coming back from a duel world: check the inventory shortly after the teleport. */
    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player p = event.getPlayer();
        // leaving a duel world etc: unowned maces must not get linked to the player
        if (!service.active(event.getFrom()) && service.active(p.getWorld())) {
            service.leaveDisabledWorld(p);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> service.enforce(p), 10L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        service.forget(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ destruction

    /** Durability ran out. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(PlayerItemBreakEvent event) {
        if (!service.active(event.getPlayer().getWorld())) return;
        UUID id = service.idOf(event.getBrokenItem());
        if (id != null) service.release(id, "break");
    }

    /** Dropped mace burnt / despawned / was cleared by a lag-clear plugin / fell in the void... */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onRemove(EntityRemoveEvent event) {
        String cause = event.getCause().name();
        if (NOT_DESTROYED.contains(cause)) return;
        Entity entity = event.getEntity();
        if (!service.active(entity.getWorld())) return; // duel worlds etc: ignore

        if (entity instanceof Item item) {
            check(item.getItemStack(), cause);
        } else if (entity instanceof LivingEntity living && !(entity instanceof Player)) {
            EntityEquipment eq = living.getEquipment();
            if (eq != null) {
                check(eq.getItemInMainHand(), cause);
                check(eq.getItemInOffHand(), cause);
            }
        }
    }

    private void check(ItemStack stack, String cause) {
        if (!service.isMace(stack)) return;
        UUID id = service.idOf(stack);
        if (id == null || service.ownerOf(id) == null) return;
        service.verifyAndRelease(id, cause);
    }
}

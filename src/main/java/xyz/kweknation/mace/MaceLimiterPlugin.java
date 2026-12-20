package xyz.kweknation.mace;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class MaceLimiterPlugin extends JavaPlugin {
    private Messages messages;
    private MaceData data;
    private MaceService service;
    private BukkitTask sweepTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = new Messages(this);
        data = new MaceData(this);
        data.load();
        service = new MaceService(this, data);

        Bukkit.getPluginManager().registerEvents(new MaceListener(this, service, data), this);

        MaceCommand command = new MaceCommand(this, service, data);
        PluginCommand pc = getCommand("mace");
        if (pc != null) {
            pc.setExecutor(command);
            pc.setTabCompleter(command);
        }

        startSweep();
        getLogger().info("KwekMaceLimiter enabled. " + data.licenses().size() + " players own a mace.");
    }

    @Override
    public void onDisable() {
        if (sweepTask != null) sweepTask.cancel();
        if (data != null) data.saveNow();
    }

    private void startSweep() {
        if (sweepTask != null) sweepTask.cancel();
        long period = Math.max(10, getConfig().getInt("settings.sweep-interval-ticks", 40));
        sweepTask = Bukkit.getScheduler().runTaskTimer(this, () -> service.sweepAll(), period, period);
    }

    public void reloadAll() {
        reloadConfig();
        messages.reload();
        service.reloadWorldRules();
        startSweep();
    }

    public Messages messages() {
        return messages;
    }
}

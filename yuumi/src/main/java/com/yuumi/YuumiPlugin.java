package com.yuumi;

import com.yuumi.command.YuumiCommand;
import com.yuumi.listener.YuumiListener;
import com.yuumi.manager.YuumiManager;
import com.yuumi.task.YuumiTickTask;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;

public final class YuumiPlugin extends JavaPlugin {

    private YuumiConfig config;
    private YuumiManager manager;

    @Override
    public void onEnable() {
        this.config = new YuumiConfig();
        this.config.load(this);

        this.manager = new YuumiManager(this, config);

        YuumiCommand cmd = new YuumiCommand(this, config, manager);
        getServer().getPluginManager().registerEvents(
                new YuumiListener(config, manager, cmd), this);

        long period = config.tickPeriodTicks();
        new YuumiTickTask(config, manager).runTaskTimer(this, period, period);

        PluginCommand pc = getCommand("yuumi");
        if (pc != null) {
            pc.setExecutor(cmd);
            pc.setTabCompleter(cmd);
        }

        getLogger().info("Yuumi enabled (tick period: " + period + ").");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            for (var rider : new ArrayList<>(manager.ridersView().keySet())) {
                manager.detach(rider, YuumiManager.DetachReason.RELOAD);
            }
        }
    }

    public YuumiConfig getYuumiConfig() { return config; }
    public YuumiManager getManager()    { return manager; }
}

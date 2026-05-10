package com.yuumi;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;

/**
 * Snapshot of config.yml — re-read on /yuumi reload. Listeners and the tick
 * task hold a reference and pick up new values on the next tick/event.
 */
public final class YuumiConfig {

    private double maxAttachDistance;
    private long tickPeriodTicks;

    private double riderScale;
    private double offsetRight;
    private double offsetUp;
    private double offsetForward;

    private double bobAmplitude;
    private double bobPeriodSeconds;

    private boolean detachOnHostDeath;
    private boolean detachOnHostQuit;
    private boolean detachOnRiderQuit;
    private boolean detachOnDimensionChange;
    private double maxStrayDistance;

    private boolean riderInvulnerable;
    private boolean cancelAttack;
    private boolean cancelBlockBreak;
    private boolean cancelBlockPlace;
    private boolean cancelItemDrop;
    private boolean cancelItemPickup;

    // Q — Prowling Projectile.
    private boolean zapEnabled;
    private double zapDamage;
    private double zapRange;
    private double zapConeDegrees;
    private long zapCooldownSeconds;
    private int zapSlowDurationTicks;
    private int zapSlowAmplifier;
    private double zapKnockback;

    // E — Zoomies.
    private boolean healEnabled;
    private double healAmount;
    private long healCooldownSeconds;
    private int healSpeedDurationTicks;
    private int healSpeedAmplifier;

    // Passive — Bop'n'Block analogue.
    private boolean passiveEnabled;
    private long passiveHealPeriodSeconds;
    private double passiveHealAmount;

    private FileConfiguration root;

    public void load(Plugin plugin) {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();
        FileConfiguration c = plugin.getConfig();
        this.root = c;

        this.maxAttachDistance = c.getDouble("max-attach-distance", 8.0);
        this.tickPeriodTicks   = Math.max(1, c.getLong("tick-period-ticks", 1));

        this.riderScale    = clamp(c.getDouble("rider-scale", 0.45), 0.0625, 16.0);
        this.offsetRight   = c.getDouble("offset.right", 0.85);
        this.offsetUp      = c.getDouble("offset.up", 1.15);
        this.offsetForward = c.getDouble("offset.forward", 0.0);

        this.bobAmplitude     = c.getDouble("bob-amplitude", 0.06);
        this.bobPeriodSeconds = Math.max(0.1, c.getDouble("bob-period-seconds", 2.0));

        this.detachOnHostDeath       = c.getBoolean("detach.on-host-death", true);
        this.detachOnHostQuit        = c.getBoolean("detach.on-host-quit", true);
        this.detachOnRiderQuit       = c.getBoolean("detach.on-rider-quit", true);
        this.detachOnDimensionChange = c.getBoolean("detach.on-dimension-change", true);
        this.maxStrayDistance        = c.getDouble("detach.max-stray-distance", 16.0);

        this.riderInvulnerable = c.getBoolean("rider.invulnerable", true);
        this.cancelAttack      = c.getBoolean("rider.cancel-attack", false);
        this.cancelBlockBreak  = c.getBoolean("rider.cancel-block-break", false);
        this.cancelBlockPlace  = c.getBoolean("rider.cancel-block-place", false);
        this.cancelItemDrop    = c.getBoolean("rider.cancel-item-drop", true);
        this.cancelItemPickup  = c.getBoolean("rider.cancel-item-pickup", false);

        this.zapEnabled           = c.getBoolean("zap.enabled", true);
        this.zapDamage            = c.getDouble("zap.damage", 4.0);
        this.zapRange             = c.getDouble("zap.range", 16.0);
        this.zapConeDegrees       = c.getDouble("zap.cone-degrees", 360);
        this.zapCooldownSeconds   = c.getLong("zap.cooldown-seconds", 4);
        this.zapSlowDurationTicks = c.getInt("zap.slow-duration-ticks", 40);
        this.zapSlowAmplifier     = c.getInt("zap.slow-amplifier", 1);
        this.zapKnockback         = c.getDouble("zap.knockback-strength", 0.4);

        this.healEnabled            = c.getBoolean("heal.enabled", true);
        this.healAmount             = c.getDouble("heal.amount", 5.0);
        this.healCooldownSeconds    = c.getLong("heal.cooldown-seconds", 6);
        this.healSpeedDurationTicks = c.getInt("heal.speed-duration-ticks", 60);
        this.healSpeedAmplifier     = c.getInt("heal.speed-amplifier", 1);

        this.passiveEnabled         = c.getBoolean("passive.enabled", true);
        this.passiveHealPeriodSeconds = Math.max(1, c.getLong("passive.heal-period-seconds", 4));
        this.passiveHealAmount      = c.getDouble("passive.heal-amount", 1.0);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public double maxAttachDistance() { return maxAttachDistance; }
    public long tickPeriodTicks()     { return tickPeriodTicks; }

    public double riderScale()    { return riderScale; }
    public double offsetRight()   { return offsetRight; }
    public double offsetUp()      { return offsetUp; }
    public double offsetForward() { return offsetForward; }

    public double bobAmplitude()     { return bobAmplitude; }
    public double bobPeriodSeconds() { return bobPeriodSeconds; }

    public boolean detachOnHostDeath()       { return detachOnHostDeath; }
    public boolean detachOnHostQuit()        { return detachOnHostQuit; }
    public boolean detachOnRiderQuit()       { return detachOnRiderQuit; }
    public boolean detachOnDimensionChange() { return detachOnDimensionChange; }
    public double maxStrayDistance()         { return maxStrayDistance; }

    public boolean riderInvulnerable() { return riderInvulnerable; }
    public boolean cancelAttack()      { return cancelAttack; }
    public boolean cancelBlockBreak()  { return cancelBlockBreak; }
    public boolean cancelBlockPlace()  { return cancelBlockPlace; }
    public boolean cancelItemDrop()    { return cancelItemDrop; }
    public boolean cancelItemPickup()  { return cancelItemPickup; }

    public boolean zapEnabled()        { return zapEnabled; }
    public double zapDamage()          { return zapDamage; }
    public double zapRange()           { return zapRange; }
    public double zapConeDegrees()     { return zapConeDegrees; }
    public long zapCooldownSeconds()   { return zapCooldownSeconds; }
    public int zapSlowDurationTicks()  { return zapSlowDurationTicks; }
    public int zapSlowAmplifier()      { return zapSlowAmplifier; }
    public double zapKnockback()       { return zapKnockback; }

    public boolean healEnabled()           { return healEnabled; }
    public double healAmount()             { return healAmount; }
    public long healCooldownSeconds()      { return healCooldownSeconds; }
    public int healSpeedDurationTicks()    { return healSpeedDurationTicks; }
    public int healSpeedAmplifier()        { return healSpeedAmplifier; }

    public boolean passiveEnabled()         { return passiveEnabled; }
    public long passiveHealPeriodSeconds()  { return passiveHealPeriodSeconds; }
    public double passiveHealAmount()       { return passiveHealAmount; }

    public String message(String key, String fallback) {
        return root.getString("messages." + key, fallback);
    }
}

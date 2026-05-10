package com.yuumi.task;

import com.yuumi.YuumiConfig;
import com.yuumi.manager.YuumiManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Drives each rider to their host's right shoulder and queues detaches for
 * pairs that became invalid since last tick (offline, dimension swap, host
 * death, stray distance). Also fires the passive heal pulse.
 *
 * Runs every {@link YuumiConfig#tickPeriodTicks()} server ticks; the bob
 * phase advances by that period so the wave frequency stays correct
 * regardless of how often we're scheduled.
 */
public final class YuumiTickTask extends BukkitRunnable {

    /** How often to refresh the rider's action-bar HUD, in server ticks. */
    private static final long HUD_REFRESH_TICKS = 4L;

    private static final LegacyComponentSerializer LEGACY =
            LegacyComponentSerializer.legacyAmpersand();

    private final YuumiConfig config;
    private final YuumiManager manager;

    /** Server-tick counter for the bob phase. Advances by tickPeriodTicks
     *  each invocation so a longer scheduling period doesn't slow the bob. */
    private long ticks = 0;
    private long lastHudTick = -HUD_REFRESH_TICKS;

    public YuumiTickTask(YuumiConfig config, YuumiManager manager) {
        this.config = config;
        this.manager = manager;
    }

    @Override
    public void run() {
        ticks += config.tickPeriodTicks();

        manager.tickPassive();

        boolean refreshHud = ticks - lastHudTick >= HUD_REFRESH_TICKS;
        if (refreshHud) lastHudTick = ticks;

        Map<UUID, UUID> snapshot = new HashMap<>(manager.ridersView());
        Iterator<Map.Entry<UUID, UUID>> it = snapshot.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, UUID> e = it.next();
            UUID riderId = e.getKey();
            UUID hostId = e.getValue();

            Player rider = Bukkit.getPlayer(riderId);
            Player host = Bukkit.getPlayer(hostId);

            if (rider == null || !rider.isOnline()) {
                manager.detach(riderId, YuumiManager.DetachReason.RIDER_QUIT);
                continue;
            }
            if (host == null || !host.isOnline()) {
                manager.detach(riderId, YuumiManager.DetachReason.HOST_QUIT);
                continue;
            }
            if (host.isDead()) {
                manager.detach(riderId, YuumiManager.DetachReason.HOST_DEATH);
                continue;
            }
            if (config.detachOnDimensionChange()
                    && rider.getWorld() != host.getWorld()) {
                manager.detach(riderId, YuumiManager.DetachReason.DIMENSION_CHANGE);
                continue;
            }

            ArmorStand mount = manager.mountOf(riderId);
            if (mount == null || !mount.isValid()) {
                // Mount is gone (chunk unload, /kill, plugin interfere) —
                // tear down the pair rather than try to recover blindly.
                manager.detach(riderId, YuumiManager.DetachReason.STRAY);
                continue;
            }

            Location target = computeTarget(host);
            if (rider.getWorld() == host.getWorld()
                    && rider.getLocation().distanceSquared(host.getLocation())
                       > config.maxStrayDistance() * config.maxStrayDistance()) {
                manager.detach(riderId, YuumiManager.DetachReason.STRAY);
                continue;
            }

            // Move the mount, NOT the rider. The rider is a passenger of
            // the mount; vehicle-position interpolation drags them along
            // smoothly without ever touching their camera.
            mount.teleport(target);

            if (refreshHud) sendCooldownHud(rider);
        }
    }

    private void sendCooldownHud(Player rider) {
        long zMs = manager.zapCooldownRemainingMs(rider.getUniqueId());
        long hMs = manager.healCooldownRemainingMs(rider.getUniqueId());
        String z = zMs <= 0 ? "&aready" : String.format(Locale.ROOT, "&c%.1fs", zMs / 1000.0);
        String h = hMs <= 0 ? "&aready" : String.format(Locale.ROOT, "&c%.1fs", hMs / 1000.0);
        Component bar = LEGACY.deserialize(
                "&dQ &7" + z + "  &8|  &dE &7" + h);
        rider.sendActionBar(bar);
    }

    private Location computeTarget(Player host) {
        Location h = host.getLocation();
        double yawRad = Math.toRadians(h.getYaw());

        // Bukkit yaw: 0=south(+Z), 90=west(-X). Forward = (-sin,0,cos).
        // Right shoulder = forward × up = (-cos,0,-sin). Verified at yaw 0:
        // facing south, right hand points west (-X) → (-1,0,0). ✓
        double fx = -Math.sin(yawRad);
        double fz =  Math.cos(yawRad);
        double rx = -Math.cos(yawRad);
        double rz = -Math.sin(yawRad);

        double bob = 0.0;
        if (config.bobAmplitude() > 0) {
            double periodTicks = config.bobPeriodSeconds() * 20.0;
            bob = Math.sin((ticks / periodTicks) * 2 * Math.PI)
                    * config.bobAmplitude();
        }

        double x = h.getX() + rx * config.offsetRight() + fx * config.offsetForward();
        double y = h.getY() + config.offsetUp() + bob;
        double z = h.getZ() + rz * config.offsetRight() + fz * config.offsetForward();

        return new Location(h.getWorld(), x, y, z);
    }
}

package com.yuumi.listener;

import com.yuumi.YuumiConfig;
import com.yuumi.command.YuumiCommand;
import com.yuumi.manager.YuumiManager;
import com.yuumi.util.Text;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.block.Action;

import java.util.UUID;

/**
 * Enforces "rider is a passive companion who can cast" — block break/place,
 * drops/pickups are blocked. Left click is the zap ability, right click
 * is the heal ability while attached. Auto-detach hooks live here too.
 */
public final class YuumiListener implements Listener {

    private final YuumiConfig config;
    private final YuumiManager manager;
    private final YuumiCommand command;

    public YuumiListener(YuumiConfig config, YuumiManager manager, YuumiCommand command) {
        this.config = config;
        this.manager = manager;
        this.command = command;
    }

    // ---- Crash recovery ---------------------------------------------------

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent e) {
        manager.scrubStuckRiderOnJoin(e.getPlayer());
    }

    // ---- Mount lifecycle --------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onRiderDismount(EntityDismountEvent e) {
        // While the rider is in the mounts map they're considered "still
        // attached", so any dismount attempt (sneak key, vanilla auto-eject
        // on chunk edge, etc.) gets cancelled. Our own detach() removes the
        // mount entry FIRST, so its eject() call passes through.
        if (!(e.getEntity() instanceof Player p)) return;
        if (manager.mountOf(p.getUniqueId()) != null) {
            e.setCancelled(true);
        }
    }

    // ---- Auto-detach triggers ---------------------------------------------

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent e) {
        var id = e.getPlayer().getUniqueId();
        if (manager.isRider(id) && config.detachOnRiderQuit()) {
            manager.detach(id, YuumiManager.DetachReason.RIDER_QUIT);
            return;
        }
        if (manager.isHost(id) && config.detachOnHostQuit()) {
            var rider = manager.riderOf(id);
            if (rider != null) manager.detach(rider, YuumiManager.DetachReason.HOST_QUIT);
        }
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent e) {
        var host = e.getEntity();
        if (manager.isHost(host.getUniqueId()) && config.detachOnHostDeath()) {
            var rider = manager.riderOf(host.getUniqueId());
            if (rider != null) manager.detach(rider, YuumiManager.DetachReason.HOST_DEATH);
        }
        if (manager.isRider(host.getUniqueId())) {
            manager.detach(host.getUniqueId(), YuumiManager.DetachReason.UNKNOWN);
        }
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        if (!config.detachOnDimensionChange()) return;
        var p = e.getPlayer();
        if (manager.isHost(p.getUniqueId())
                && e.getFrom().getWorld() != null
                && e.getTo() != null
                && e.getFrom().getWorld() != e.getTo().getWorld()) {
            var rider = manager.riderOf(p.getUniqueId());
            if (rider != null) {
                manager.detach(rider, YuumiManager.DetachReason.DIMENSION_CHANGE);
            }
        }
    }

    // ---- Rider passive restrictions ---------------------------------------

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onRiderDamaged(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (!manager.isRider(p.getUniqueId())) return;
        if (config.riderInvulnerable()) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onRiderDamagesHost(EntityDamageByEntityEvent e) {
        // Friendly-fire guard: a rider's swing or projectile must never
        // damage their own host. The rider can still hurt other players or
        // mobs — this purely shields the attached host.
        if (!(e.getEntity() instanceof Player victim)) return;
        if (!manager.isHost(victim.getUniqueId())) return;

        Player attacker = null;
        if (e.getDamager() instanceof Player p) {
            attacker = p;
        } else if (e.getDamager() instanceof Projectile proj
                && proj.getShooter() instanceof Player p) {
            attacker = p;
        }
        if (attacker == null) return;

        UUID riderOfHost = manager.riderOf(victim.getUniqueId());
        if (riderOfHost != null && riderOfHost.equals(attacker.getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onRiderBreak(BlockBreakEvent e) {
        if (!manager.isRider(e.getPlayer().getUniqueId())) return;
        if (config.cancelBlockBreak()) {
            e.setCancelled(true);
            notifyBlocked(e.getPlayer());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onRiderPlace(BlockPlaceEvent e) {
        if (!manager.isRider(e.getPlayer().getUniqueId())) return;
        if (config.cancelBlockPlace()) {
            e.setCancelled(true);
            notifyBlocked(e.getPlayer());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onRiderPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (!manager.isRider(p.getUniqueId())) return;
        if (config.cancelItemPickup()) e.setCancelled(true);
    }

    // ---- Ability bindings -------------------------------------------------

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onRiderInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (!manager.isRider(p.getUniqueId())) return;

        Action action = e.getAction();
        if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
            if (!config.zapEnabled()) return;
            e.setCancelled(true);
            command.reportAbility(p, manager.castZap(p), "zap");
        } else if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
            if (!config.healEnabled()) return;
            e.setCancelled(true);
            command.reportAbility(p, manager.castHeal(p), "heal");
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onRiderLeftClickEntity(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player p)) return;
        if (!manager.isRider(p.getUniqueId())) return;
        if (!config.zapEnabled()) return;

        // Left-clicking an entity doesn't fire PlayerInteractEvent, so we
        // convert the melee swing into a zap and cancel the damage.
        e.setCancelled(true);
        LivingEntity target = (e.getEntity() instanceof LivingEntity le) ? le : null;
        command.reportAbility(p, manager.castZap(p, target), "zap");
    }

    @EventHandler(ignoreCancelled = true)
    public void onRiderDrop(PlayerDropItemEvent e) {
        Player p = e.getPlayer();
        if (!manager.isRider(p.getUniqueId())) return;
        if (config.zapEnabled()) {
            e.setCancelled(true);
            command.reportAbility(p, manager.castZap(p), "zap");
            return;
        }
        if (config.cancelItemDrop()) {
            e.setCancelled(true);
            notifyBlocked(p);
        }
    }

    private void notifyBlocked(Player p) {
        p.sendMessage(Text.legacy(config.message("rider-blocked-action",
                "&7You can't do that while attached.")));
    }
}

package com.yuumi.manager;

import com.yuumi.YuumiConfig;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Animals;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Bee;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hoglin;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Monster;
import org.bukkit.entity.PolarBear;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowman;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Tracks who is attached to whom and owns the side effects of attaching:
 * shrinks the rider, applies invulnerability, restores everything on detach,
 * and fires the ability casts (zap, heal). Bukkit-thread only.
 */
public final class YuumiManager {

    private final Plugin plugin;
    private final YuumiConfig config;

    /** PDC marker stamped on attached riders so we can recover from a crash. */
    private final NamespacedKey attachedKey;

    /** rider UUID -> host UUID. */
    private final Map<UUID, UUID> riderToHost = new HashMap<>();
    /** host UUID -> rider UUID. */
    private final Map<UUID, UUID> hostToRider = new HashMap<>();

    /** rider UUID -> snapshot of mutated state. */
    private final Map<UUID, RiderSnapshot> snapshots = new HashMap<>();

    /** rider UUID -> invisible marker stand the rider rides as a passenger.
     *  We move the stand each tick instead of teleporting the player; this
     *  avoids the per-tick teleport handshake that locks the rider's
     *  camera. The stand is the vehicle, the rider is the passenger, and
     *  vehicle interpolation does the rest. */
    private final Map<UUID, ArmorStand> mounts = new HashMap<>();

    /** rider UUID -> last cast time (ms) for each ability. */
    private final Map<UUID, Long> zapLastUsedMs = new HashMap<>();
    private final Map<UUID, Long> healLastUsedMs = new HashMap<>();

    /** rider UUID -> last passive tick time (ms). */
    private final Map<UUID, Long> passiveLastTickMs = new HashMap<>();

    public YuumiManager(Plugin plugin, YuumiConfig config) {
        this.plugin = plugin;
        this.config = config;
        this.attachedKey = new NamespacedKey(plugin, "attached");
    }

    // ---- State queries -----------------------------------------------------

    public boolean isRider(UUID id)    { return riderToHost.containsKey(id); }
    public boolean isHost(UUID id)     { return hostToRider.containsKey(id); }
    public boolean isAttached(UUID id) { return isRider(id) || isHost(id); }

    public UUID hostOf(UUID rider)  { return riderToHost.get(rider); }
    public UUID riderOf(UUID host)  { return hostToRider.get(host); }

    public Map<UUID, UUID> ridersView() {
        return Collections.unmodifiableMap(riderToHost);
    }

    // ---- Attach / detach ---------------------------------------------------

    public void attach(Player rider, Player host) {
        UUID rId = rider.getUniqueId();
        UUID hId = host.getUniqueId();

        riderToHost.put(rId, hId);
        hostToRider.put(hId, rId);

        snapshots.put(rId, RiderSnapshot.capture(rider));
        rider.getPersistentDataContainer().set(attachedKey, PersistentDataType.BYTE, (byte) 1);
        applyRiderState(rider);

        ArmorStand mount = host.getWorld().spawn(host.getLocation(), ArmorStand.class, s -> {
            s.setMarker(true);          // no bounding box, passenger seat at origin
            s.setVisible(false);        // no model on clients
            s.setSilent(true);
            s.setInvulnerable(true);
            s.setGravity(false);
            s.setBasePlate(false);
            s.setPersistent(false);     // never written to disk
            s.setCollidable(false);
        });
        if (!mount.addPassenger(rider)) {
            // Couldn't mount — bail before we leak the entity.
            mount.remove();
            riderToHost.remove(rId);
            hostToRider.remove(hId);
            snapshots.remove(rId);
            rider.getPersistentDataContainer().remove(attachedKey);
            return;
        }
        mounts.put(rId, mount);

        passiveLastTickMs.put(rId, System.currentTimeMillis());
        playAttachFx(host);
    }

    public void detach(UUID riderId, DetachReason reason) {
        UUID hostId = riderToHost.remove(riderId);
        if (hostId == null) return;
        hostToRider.remove(hostId);

        zapLastUsedMs.remove(riderId);
        healLastUsedMs.remove(riderId);
        passiveLastTickMs.remove(riderId);

        // Remove the mount FIRST so the dismount listener (which checks the
        // mounts map) sees the rider as un-attached and lets the dismount
        // proceed naturally.
        ArmorStand mount = mounts.remove(riderId);
        if (mount != null && mount.isValid()) {
            mount.eject();
            mount.remove();
        }

        Player rider = Bukkit.getPlayer(riderId);
        RiderSnapshot snap = snapshots.remove(riderId);
        if (rider != null && rider.isOnline() && snap != null) {
            snap.restore(rider);
            rider.getPersistentDataContainer().remove(attachedKey);
        }
        Player host = Bukkit.getPlayer(hostId);
        if (host != null && host.isOnline()) playDetachFx(host);
        // If the rider is offline, the PDC marker stays set and
        // scrubStuckRiderOnJoin handles it on next login.
    }

    /** The mount the given rider currently rides, or null if not attached. */
    public ArmorStand mountOf(UUID riderId) {
        return mounts.get(riderId);
    }

    // ---- Cooldown queries (for HUD) ---------------------------------------

    public long zapCooldownRemainingMs(UUID rider) {
        return remaining(zapLastUsedMs, rider, config.zapCooldownSeconds() * 1000L);
    }

    public long healCooldownRemainingMs(UUID rider) {
        return remaining(healLastUsedMs, rider, config.healCooldownSeconds() * 1000L);
    }

    private static long remaining(Map<UUID, Long> map, UUID id, long cdMs) {
        long last = map.getOrDefault(id, 0L);
        long left = cdMs - (System.currentTimeMillis() - last);
        return Math.max(0, left);
    }

    /**
     * Safety net: a player carrying our PDC marker but not currently tracked
     * means we crashed mid-attach. Reset their mutated fields to safe values.
     */
    public void scrubStuckRiderOnJoin(Player rider) {
        var pdc = rider.getPersistentDataContainer();
        if (!pdc.has(attachedKey, PersistentDataType.BYTE)) return;
        if (riderToHost.containsKey(rider.getUniqueId())) return;

        AttributeInstance scale = rider.getAttribute(Attribute.GENERIC_SCALE);
        if (scale != null) scale.setBaseValue(1.0);
        rider.setInvulnerable(false);
        rider.setGravity(true);
        rider.setCollidable(true);
        rider.removePotionEffect(PotionEffectType.SLOW_FALLING);

        GameMode gm = rider.getGameMode();
        boolean creativeOrSpectator = gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR;
        rider.setAllowFlight(creativeOrSpectator);
        if (!creativeOrSpectator) rider.setFlying(false);

        pdc.remove(attachedKey);
    }

    private void applyRiderState(Player rider) {
        AttributeInstance scale = rider.getAttribute(Attribute.GENERIC_SCALE);
        if (scale != null) scale.setBaseValue(config.riderScale());

        if (config.riderInvulnerable()) rider.setInvulnerable(true);

        rider.setAllowFlight(true);
        rider.setFlying(true);
        rider.setGravity(false);
        rider.setCollidable(false);

        rider.addPotionEffect(new PotionEffect(
                PotionEffectType.SLOW_FALLING,
                Integer.MAX_VALUE, 0, true, false, false));
    }

    // ---- Abilities ---------------------------------------------------------

    public AbilityResult castZap(Player rider) {
        return castZap(rider, null);
    }

    public AbilityResult castZap(Player rider, LivingEntity preferredTarget) {
        if (!config.zapEnabled())            return AbilityResult.disabled();
        if (!isRider(rider.getUniqueId()))   return AbilityResult.notAttached();

        long now = System.currentTimeMillis();
        long cdMs = config.zapCooldownSeconds() * 1000L;
        long last = zapLastUsedMs.getOrDefault(rider.getUniqueId(), 0L);
        long left = cdMs - (now - last);
        if (left > 0) return AbilityResult.cooldown(left);

        Player host = Bukkit.getPlayer(hostOf(rider.getUniqueId()));
        if (host == null) return AbilityResult.notAttached();

        double range = config.zapRange();
        double rangeSq = range * range;
        LivingEntity target = preferredTarget;
        if (target == null || !target.isValid() || target.isDead()
                || !(target instanceof Mob) || !isHostileTarget(target) || target == host
                || !target.getWorld().equals(host.getWorld())
                || target.getLocation().distanceSquared(host.getLocation()) > rangeSq) {
            target = findZapTarget(host);
        }
        if (target == null) return AbilityResult.noTarget();

        target.damage(config.zapDamage(), rider);
        if (config.zapSlowDurationTicks() > 0) {
            target.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOWNESS,
                    config.zapSlowDurationTicks(),
                    config.zapSlowAmplifier(),
                    true, true, true));
        }
        if (config.zapKnockback() > 0) {
            // Horizontal push only. The previous code did `setY(0.2)` and
            // `setVelocity(kb)` which (a) launched the target slightly up
            // and (b) replaced their current velocity (wiping any fall),
            // so a target hit while standing on a slope or pillar could
            // appear to hang in the air. Vanilla's damage() above already
            // applies the natural upward hop; we only add a horizontal
            // shove and we add it (not replace).
            Vector horizontal = target.getLocation().toVector()
                    .subtract(host.getLocation().toVector())
                    .setY(0);
            if (horizontal.lengthSquared() > 1e-6) {
                horizontal.normalize().multiply(config.zapKnockback());
                target.setVelocity(target.getVelocity().add(horizontal));
            }
        }

        spawnZapTrail(rider, target);
        zapLastUsedMs.put(rider.getUniqueId(), now);
        return AbilityResult.ok(target);
    }

    public AbilityResult castHeal(Player rider) {
        if (!config.healEnabled())           return AbilityResult.disabled();
        if (!isRider(rider.getUniqueId()))   return AbilityResult.notAttached();

        long now = System.currentTimeMillis();
        long cdMs = config.healCooldownSeconds() * 1000L;
        long last = healLastUsedMs.getOrDefault(rider.getUniqueId(), 0L);
        long left = cdMs - (now - last);
        if (left > 0) return AbilityResult.cooldown(left);

        Player host = Bukkit.getPlayer(hostOf(rider.getUniqueId()));
        if (host == null) return AbilityResult.notAttached();

        applyHeal(host, config.healAmount());
        if (config.healSpeedDurationTicks() > 0) {
            host.addPotionEffect(new PotionEffect(
                    PotionEffectType.SPEED,
                    config.healSpeedDurationTicks(),
                    config.healSpeedAmplifier(),
                    true, true, true));
        }
        host.getWorld().spawnParticle(Particle.HEART,
                host.getLocation().add(0, 1.6, 0), 6, 0.4, 0.3, 0.4, 0);
        host.getWorld().playSound(host.getLocation(),
                Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.6f, 1.6f);

        healLastUsedMs.put(rider.getUniqueId(), now);
        return AbilityResult.ok(host);
    }

    /**
     * Called by the tick task. Applies the periodic passive heal to any host
     * whose rider's last passive tick is older than the configured period.
     */
    public void tickPassive() {
        if (!config.passiveEnabled()) return;
        long now = System.currentTimeMillis();
        long periodMs = config.passiveHealPeriodSeconds() * 1000L;

        for (Map.Entry<UUID, UUID> e : new HashMap<>(riderToHost).entrySet()) {
            UUID riderId = e.getKey();
            UUID hostId = e.getValue();
            long last = passiveLastTickMs.getOrDefault(riderId, now);
            if (now - last < periodMs) continue;

            Player host = Bukkit.getPlayer(hostId);
            if (host == null || host.isDead()) continue;

            applyHeal(host, config.passiveHealAmount());
            host.getWorld().spawnParticle(Particle.HAPPY_VILLAGER,
                    host.getLocation().add(0, 1.6, 0), 2, 0.3, 0.3, 0.3, 0);
            passiveLastTickMs.put(riderId, now);
        }
    }

    // ---- Helpers -----------------------------------------------------------

    private LivingEntity findZapTarget(Player host) {
        double range = config.zapRange();
        double cone = config.zapConeDegrees();

        // cone>=360 (or host looking straight up/down so forward is degenerate)
        // means "no aiming requirement — just nearest hostile". Lots more
        // forgiving in practice, especially during mid-combat panic.
        boolean useCone = cone < 360;
        Vector forward = host.getLocation().getDirection().setY(0);
        if (forward.lengthSquared() < 1e-6) useCone = false;
        else forward.normalize();
        final double minDot = useCone ? Math.cos(Math.toRadians(cone / 2.0)) : -2.0;
        final boolean coneCheck = useCone;
        final Vector fwd = forward;

        return host.getWorld().getNearbyEntities(host.getLocation(), range, range, range)
                .stream()
                .filter(e -> e instanceof Mob && e.isValid() && !e.isDead())
                .filter(e -> e != host)
                .filter(YuumiManager::isHostileTarget)
                .filter(e -> {
                    if (!coneCheck) return true;
                    Vector toTarget = e.getLocation().toVector()
                            .subtract(host.getLocation().toVector()).setY(0);
                    if (toTarget.lengthSquared() < 1e-6) return true;
                    return fwd.dot(toTarget.normalize()) >= minDot;
                })
                .map(e -> (LivingEntity) e)
                .min(Comparator.comparingDouble(e ->
                        e.getLocation().distanceSquared(host.getLocation())))
                .orElse(null);
    }

    /**
     * Don't zap friends. Monsters are fair game. A few hostile/neutral animals
     * (Hoglin, PolarBear, untamed Wolf, angry Bee) are also allowed. Passive
     * animals, villagers, golems, and snowmen are protected.
     */
    private static boolean isHostileTarget(Entity e) {
        if (e instanceof Monster)            return true;
        if (e instanceof Hoglin)             return true;
        if (e instanceof PolarBear)          return true;
        if (e instanceof Wolf w)             return !w.isTamed();
        if (e instanceof Bee b)              return b.getAnger() > 0;
        if (e instanceof Animals)            return false;
        if (e instanceof AbstractVillager)   return false;
        if (e instanceof IronGolem)          return false;
        if (e instanceof Snowman)            return false;
        if (e instanceof Tameable t && t.isTamed()) return false;
        return true;
    }

    private static void playAttachFx(Player host) {
        Location at = host.getLocation().add(0, 1.0, 0);
        host.getWorld().playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.6f, 1.6f);
        // Pink heart ring around the host's torso to make the attachment
        // visible to bystanders too — not just a chat message.
        for (int i = 0; i < 16; i++) {
            double a = (2 * Math.PI * i) / 16.0;
            host.getWorld().spawnParticle(Particle.HEART,
                    at.clone().add(Math.cos(a) * 0.9, 0, Math.sin(a) * 0.9),
                    1, 0, 0, 0, 0);
        }
    }

    private static void playDetachFx(Player host) {
        Location at = host.getLocation().add(0, 1.0, 0);
        host.getWorld().playSound(at, Sound.BLOCK_BEACON_DEACTIVATE, 0.4f, 1.4f);
        host.getWorld().spawnParticle(Particle.END_ROD, at, 12, 0.4, 0.4, 0.4, 0.04);
    }

    private static void applyHeal(Player target, double amount) {
        AttributeInstance maxHpAttr = target.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        double maxHp = maxHpAttr != null ? maxHpAttr.getValue() : 20.0;
        target.setHealth(Math.min(maxHp, target.getHealth() + amount));
    }

    private static void spawnZapTrail(Player rider, Entity target) {
        Location from = rider.getLocation().add(0, 0.5, 0);
        Location to = target.getLocation().add(0, 1.0, 0);
        Vector path = to.toVector().subtract(from.toVector());
        double distance = path.length();
        int steps = Math.max(4, (int) (distance * 4));
        Vector step = path.multiply(1.0 / steps);
        Location p = from.clone();
        for (int i = 0; i < steps; i++) {
            p.add(step);
            rider.getWorld().spawnParticle(Particle.END_ROD, p, 1, 0, 0, 0, 0);
        }
        target.getWorld().playSound(target.getLocation(),
                Sound.ENTITY_ALLAY_ITEM_THROWN, 0.7f, 1.8f);
    }

    // ---- Snapshot ----------------------------------------------------------

    private record RiderSnapshot(
            double scale,
            boolean invulnerable,
            boolean allowFlight,
            boolean flying,
            boolean gravity,
            boolean collidable
    ) {
        static RiderSnapshot capture(Player p) {
            AttributeInstance s = p.getAttribute(Attribute.GENERIC_SCALE);
            return new RiderSnapshot(
                    s != null ? s.getBaseValue() : 1.0,
                    p.isInvulnerable(),
                    p.getAllowFlight(),
                    p.isFlying(),
                    p.hasGravity(),
                    p.isCollidable());
        }

        void restore(Player p) {
            AttributeInstance s = p.getAttribute(Attribute.GENERIC_SCALE);
            if (s != null) s.setBaseValue(scale);
            p.setInvulnerable(invulnerable);
            GameMode current = p.getGameMode();
            boolean creativeOrSpectator = current == GameMode.CREATIVE
                    || current == GameMode.SPECTATOR;
            p.setAllowFlight(allowFlight || creativeOrSpectator);
            p.setFlying(flying && p.getAllowFlight());
            p.setGravity(gravity);
            p.setCollidable(collidable);
            p.removePotionEffect(PotionEffectType.SLOW_FALLING);
        }
    }

    public enum DetachReason {
        SELF_REQUEST, HOST_DETACHED, HOST_DEATH, HOST_QUIT,
        RIDER_QUIT, DIMENSION_CHANGE, STRAY, RELOAD, UNKNOWN
    }
}

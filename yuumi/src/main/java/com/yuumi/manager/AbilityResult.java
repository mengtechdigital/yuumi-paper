package com.yuumi.manager;

import org.bukkit.entity.LivingEntity;

/**
 * Outcome of an ability cast — sealed so the caller has a closed set of
 * branches to render player-facing feedback. Cooldown ms is the remaining
 * time, not the total cooldown.
 */
public sealed interface AbilityResult {

    static AbilityResult ok(LivingEntity target)    { return new Ok(target); }
    static AbilityResult cooldown(long remainingMs) { return new Cooldown(remainingMs); }
    static AbilityResult disabled()                 { return Disabled.INSTANCE; }
    static AbilityResult notAttached()              { return NotAttached.INSTANCE; }
    static AbilityResult noTarget()                 { return NoTarget.INSTANCE; }

    record Ok(LivingEntity target) implements AbilityResult {}
    record Cooldown(long remainingMs) implements AbilityResult {}

    final class Disabled implements AbilityResult {
        static final Disabled INSTANCE = new Disabled();
        private Disabled() {}
    }
    final class NotAttached implements AbilityResult {
        static final NotAttached INSTANCE = new NotAttached();
        private NotAttached() {}
    }
    final class NoTarget implements AbilityResult {
        static final NoTarget INSTANCE = new NoTarget();
        private NoTarget() {}
    }
}

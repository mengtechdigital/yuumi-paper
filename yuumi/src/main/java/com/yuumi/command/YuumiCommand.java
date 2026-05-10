package com.yuumi.command;

import com.yuumi.YuumiConfig;
import com.yuumi.YuumiPlugin;
import com.yuumi.manager.AbilityResult;
import com.yuumi.manager.YuumiManager;
import com.yuumi.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class YuumiCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBS = Arrays.asList(
            "attach", "detach", "heal", "zap", "info", "help", "reload");

    private final YuumiPlugin plugin;
    private final YuumiConfig config;
    private final YuumiManager manager;

    public YuumiCommand(YuumiPlugin plugin, YuumiConfig config, YuumiManager manager) {
        this.plugin = plugin;
        this.config = config;
        this.manager = manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) { sendHelp(sender); return true; }
        String sub = args[0].toLowerCase(Locale.ROOT);

        if (sub.equals("reload")) {
            if (!sender.hasPermission("yuumi.reload")) {
                sender.sendMessage(msg("no-permission", "&cYou don't have permission to do that."));
                return true;
            }
            for (UUID rider : new ArrayList<>(manager.ridersView().keySet())) {
                manager.detach(rider, YuumiManager.DetachReason.RELOAD);
            }
            config.load(plugin);
            sender.sendMessage(msg("reloaded", "&aYuumi config reloaded."));
            return true;
        }
        if (sub.equals("help")) { sendHelp(sender); return true; }

        if (!(sender instanceof Player player)) {
            sender.sendMessage(msg("player-only", "&cOnly players can run that."));
            return true;
        }
        if (!player.hasPermission("yuumi.use")) {
            player.sendMessage(msg("no-permission", "&cYou don't have permission to do that."));
            return true;
        }

        switch (sub) {
            case "attach"          -> handleAttach(player, args);
            case "detach"          -> handleDetach(player);
            case "heal", "e"       -> reportAbility(player, manager.castHeal(player), "heal");
            case "zap", "q"        -> reportAbility(player, manager.castZap(player), "zap");
            case "info"            -> handleInfo(player);
            default                -> sendHelp(player);
        }
        return true;
    }

    // ---- Subcommand handlers ----------------------------------------------

    private void handleAttach(Player rider, String[] args) {
        if (args.length < 2) {
            rider.sendMessage(prefix() + "Usage: /yuumi attach <player>");
            return;
        }
        if (manager.isAttached(rider.getUniqueId())) {
            rider.sendMessage(msg("already-attached", "&cYou're already attached to someone."));
            return;
        }

        Player host = Bukkit.getPlayerExact(args[1]);
        if (host == null) {
            rider.sendMessage(msg("player-not-found", "&cThat player isn't online."));
            return;
        }
        if (host.equals(rider)) {
            rider.sendMessage(msg("cannot-attach-self", "&cYou can't attach to yourself."));
            return;
        }
        if (manager.isAttached(host.getUniqueId())) {
            rider.sendMessage(Text.render(
                    prefix() + config.message("target-busy",
                            "&c{target} is already a host or already a rider."),
                    Map.of("target", host.getName())));
            return;
        }
        if (host.getWorld() != rider.getWorld()
                || host.getLocation().distance(rider.getLocation()) > config.maxAttachDistance()) {
            rider.sendMessage(Text.render(
                    prefix() + config.message("too-far",
                            "&cYou're too far from {target} to attach."),
                    Map.of("target", host.getName())));
            return;
        }

        manager.attach(rider, host);
        sendMultiline(rider, Text.render(
                config.message("attached-rider",
                        "&aYou are now floating beside &d{host}&a.\n"
                                + "&7Heal: &fright-click&7. Zap: &fleft-click&7.\n"
                                + "&7Or: &f/yuumi heal&7, &f/yuumi zap&7, &f/yuumi detach&7."),
                Map.of("host", host.getName())));
        host.sendMessage(Text.render(
                prefix() + config.message("attached-host",
                        "&d{rider}&a is now attached to you. They can heal you and zap your enemies."),
                Map.of("rider", rider.getName())));
    }

    private void sendMultiline(Player p, String rendered) {
        // YAML's `|-` block keeps newlines literally; sendMessage(String)
        // does NOT split them on Paper, so do it ourselves to avoid one
        // ugly run-on chat line.
        for (String line : rendered.split("\n")) {
            p.sendMessage(prefix() + line);
        }
    }

    private void handleDetach(Player p) {
        UUID id = p.getUniqueId();
        if (manager.isRider(id)) {
            UUID hostId = manager.hostOf(id);
            manager.detach(id, YuumiManager.DetachReason.SELF_REQUEST);
            Player host = hostId != null ? Bukkit.getPlayer(hostId) : null;
            p.sendMessage(Text.render(
                    prefix() + config.message("detached-rider",
                            "&7You floated away from &d{host}&7."),
                    Map.of("host", host != null ? host.getName() : "your host")));
            if (host != null) {
                host.sendMessage(Text.render(
                        prefix() + config.message("detached-host",
                                "&7&d{rider}&7 floated away."),
                        Map.of("rider", p.getName())));
            }
            return;
        }
        if (manager.isHost(id)) {
            UUID riderId = manager.riderOf(id);
            manager.detach(riderId, YuumiManager.DetachReason.HOST_DETACHED);
            Player rider = riderId != null ? Bukkit.getPlayer(riderId) : null;
            p.sendMessage(msg("detached-self", "&7You sent your companion away."));
            if (rider != null) {
                rider.sendMessage(Text.render(
                        prefix() + config.message("detached-rider",
                                "&7You floated away from &d{host}&7."),
                        Map.of("host", p.getName())));
            }
            return;
        }
        p.sendMessage(msg("not-attached", "&cYou aren't attached to anyone."));
    }

    private void handleInfo(Player p) {
        UUID id = p.getUniqueId();
        if (manager.isHost(id)) {
            UUID riderId = manager.riderOf(id);
            Player rider = riderId != null ? Bukkit.getPlayer(riderId) : null;
            p.sendMessage(Text.render(
                    prefix() + config.message("info-host", "&7You are hosting &d{rider}&7."),
                    Map.of("rider", rider != null ? rider.getName() : "?")));
            return;
        }
        if (manager.isRider(id)) {
            UUID hostId = manager.hostOf(id);
            Player host = hostId != null ? Bukkit.getPlayer(hostId) : null;
            p.sendMessage(Text.render(
                    prefix() + config.message("info-rider", "&7You are attached to &d{host}&7."),
                    Map.of("host", host != null ? host.getName() : "?")));
            return;
        }
        p.sendMessage(msg("info-none", "&7You aren't attached to anyone."));
    }

    /** Centralised feedback rendering for ability casts (heal / zap). */
    public void reportAbility(Player rider, AbilityResult result, String abilityKey) {
        switch (result) {
            case AbilityResult.Ok ok -> {
                // Heal targets the host (Player); zap targets a hostile mob
                // (any LivingEntity). Branch on instance, not the key — that
                // way a refactor that swaps the key string doesn't crash.
                if (ok.target() instanceof Player host) {
                    rider.sendMessage(Text.render(
                            prefix() + config.message("heal-cast", "&aHealed &d{host}&a."),
                            Map.of("host", host.getName())));
                } else {
                    rider.sendMessage(Text.render(
                            prefix() + config.message("zap-hit", "&dZapped &c{target}&d!"),
                            Map.of("target", entityName(ok.target()))));
                }
            }
            case AbilityResult.Cooldown cd ->
                rider.sendMessage(Text.render(
                        prefix() + config.message("ability-on-cooldown",
                                "&7That ability is on cooldown ({seconds}s)."),
                        Map.of("seconds", String.format(Locale.ROOT, "%.1f",
                                cd.remainingMs() / 1000.0))));
            case AbilityResult.Disabled ignored ->
                rider.sendMessage(msg("ability-disabled", "&7That ability is disabled."));
            case AbilityResult.NotAttached ignored ->
                rider.sendMessage(msg("not-attached", "&cYou aren't attached to anyone."));
            case AbilityResult.NoTarget ignored -> {
                UUID hostId = manager.hostOf(rider.getUniqueId());
                Player host = hostId != null ? Bukkit.getPlayer(hostId) : null;
                rider.sendMessage(Text.render(
                        prefix() + config.message("zap-no-target",
                                "&7No enemy in front of {host} to zap."),
                        Map.of("host", host != null ? host.getName() : "your host")));
            }
        }
    }

    private static String entityName(org.bukkit.entity.LivingEntity e) {
        if (e.customName() != null) {
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                    .plainText().serialize(e.customName());
        }
        return e.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    // ---- Helpers ----------------------------------------------------------

    private void sendHelp(CommandSender s) {
        s.sendMessage(prefix() + Text.legacy("&7Yuumi commands:"));
        s.sendMessage(Text.legacy("  &f/yuumi attach <player> &7- attach to a host"));
        s.sendMessage(Text.legacy("  &f/yuumi detach &7- leave / dismiss your companion"));
        s.sendMessage(Text.legacy("  &f/yuumi info &7- show your attach status"));
        s.sendMessage(Text.legacy("&7Abilities while attached:"));
        s.sendMessage(Text.legacy("  &dHeal &7→ &fright-click &7(or &f/yuumi heal&7)"));
        s.sendMessage(Text.legacy("  &dZap  &7→ &fleft-click &7(or &f/yuumi zap&7)"));
    }

    private String msg(String key, String fallback) {
        return prefix() + Text.legacy(config.message(key, fallback));
    }

    private String prefix() {
        return Text.legacy(config.message("prefix", "&d[Yuumi] &r"));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command,
                                      String alias, String[] args) {
        if (args.length == 1) {
            String partial = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (String s : SUBS) if (s.startsWith(partial)) out.add(s);
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("attach")
                && sender instanceof Player s) {
            String partial = args[1].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (!s.canSee(p)) continue;
                if (s.equals(p)) continue;
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(partial)) {
                    out.add(p.getName());
                }
            }
            return out;
        }
        return Collections.emptyList();
    }
}

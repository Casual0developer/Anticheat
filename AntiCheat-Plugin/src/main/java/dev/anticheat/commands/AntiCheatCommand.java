package dev.anticheat.commands;

import dev.anticheat.AntiCheatPlugin;
import dev.anticheat.managers.HistoryManager;
import dev.anticheat.utils.ColorUtil;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class AntiCheatCommand implements CommandExecutor, TabCompleter {

    private final AntiCheatPlugin plugin;

    public AntiCheatCommand(AntiCheatPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String prefix = plugin.getConfig().getString("messages.prefix", "&8[&cAntiCheat&8] ");

        if (!sender.hasPermission("anticheat.admin")) {
            sender.sendMessage(ColorUtil.colorize(prefix + plugin.getConfig()
                    .getString("messages.no-permission", "&cNo permission.")));
            return true;
        }

        if (args.length == 0) { sendHelp(sender); return true; }

        switch (args[0].toLowerCase()) {

            case "reload" -> {
                plugin.reloadConfig();
                sender.sendMessage(ColorUtil.colorize(prefix + "&aReloaded."));
            }

            case "status" -> {
                String mode = plugin.getConfig().getString("punishment.mode", "temp");
                int days    = plugin.getConfig().getInt("ban.duration-days", 30);
                String modeDisplay = switch (mode) {
                    case "kick"      -> "&eKick only";
                    case "permanent" -> "&4Permanent ban";
                    case "alert"     -> "&bAlerts only";
                    default          -> "&cTemp ban &8(&f" + days + "d&8)";
                };
                sender.sendMessage(ColorUtil.colorize("&8--- &cAntiCheat Status &8---"));
                sender.sendMessage(ColorUtil.colorize("&7Version:          &f" + plugin.getDescription().getVersion()));
                sender.sendMessage(ColorUtil.colorize("&7Punishment Mode:  " + modeDisplay));
                sender.sendMessage(ColorUtil.colorize("&7IP Ban:           &f" + plugin.getConfig().getBoolean("ban.ip-ban", true)));
                sender.sendMessage(ColorUtil.colorize("&7Proxy Check:      &f" + plugin.getConfig().getBoolean("ban.proxy-check.enabled", false)));
                sender.sendMessage(ColorUtil.colorize("&7Debug Mode:       &f" + plugin.getConfig().getBoolean("debug.enabled", false)));
                sender.sendMessage(ColorUtil.colorize("&7(Use /anticheat punishments to manage punishment & alert settings)"));
                sender.sendMessage(ColorUtil.colorize("&7Online Players:   &f" + Bukkit.getOnlinePlayers().size()));
                sender.sendMessage(ColorUtil.colorize("&7Whitelisted:      &f" + plugin.getWhitelistManager().getAll().size()));
            }

            case "punishments" -> handlePunishments(sender, args, prefix);

            case "whitelist" -> {
                if (args.length < 2) {
                    sender.sendMessage(ColorUtil.colorize(prefix + "&cUsage: /anticheat whitelist <add|remove|list> [player]"));
                    return true;
                }
                handleWhitelist(sender, args, prefix);
            }

            case "unban" -> {
                if (args.length < 2) {
                    sender.sendMessage(ColorUtil.colorize(prefix + "&cUsage: /anticheat unban <player>"));
                    return true;
                }
                handleUnban(sender, args[1], prefix);
            }

            case "history" -> {
                if (args.length < 2) {
                    sender.sendMessage(ColorUtil.colorize(prefix + "&cUsage: /anticheat history <player>"));
                    return true;
                }
                handleHistory(sender, args[1], prefix);
            }

            default -> sendHelp(sender);
        }

        return true;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Punishments
    // ─────────────────────────────────────────────────────────────────────────

    private void handlePunishments(CommandSender sender, String[] args, String prefix) {
        // /anticheat punishments               → show current mode
        // /anticheat punishments kick          → set kick mode
        // /anticheat punishments ban 30d       → set temp ban
        // /anticheat punishments ban permanent → set permanent ban

        if (args.length < 2) {
            sendPunishmentStatus(sender, prefix);
            return;
        }

        switch (args[1].toLowerCase()) {

            case "kick" -> {
                setPunishMode("kick");
                sender.sendMessage(ColorUtil.colorize(prefix
                        + "&aPunishment set to &eKick&a."));
            }

            case "ban" -> {
                if (args.length < 3) {
                    sender.sendMessage(ColorUtil.colorize(prefix
                            + "&cUsage: /anticheat punishments ban <30d|permanent>"));
                    return;
                }
                switch (args[2].toLowerCase()) {
                    case "30d", "temp", "temporary" -> {
                        setPunishMode("temp");
                        int days = plugin.getConfig().getInt("ban.duration-days", 30);
                        sender.sendMessage(ColorUtil.colorize(prefix
                                + "&aPunishment set to &cTemp Ban &8(&f" + days + " days&8)&a."));
                    }
                    case "permanent", "perm" -> {
                        setPunishMode("permanent");
                        sender.sendMessage(ColorUtil.colorize(prefix
                                + "&aPunishment set to &4Permanent Ban&a."));
                    }
                    default -> sender.sendMessage(ColorUtil.colorize(prefix
                            + "&cUnknown option — use: 30d or permanent"));
                }
            }

            case "alerts" -> {
                if (args.length >= 3) {
                    // /anticheat punishments alerts <all|staff|ops>  → set recipient
                    String who = args[2].toLowerCase();
                    if (!who.equals("all") && !who.equals("staff") && !who.equals("ops")) {
                        sender.sendMessage(ColorUtil.colorize(prefix
                                + "&cUsage: /anticheat punishments alerts <all|staff|ops>"));
                        return;
                    }
                    plugin.getConfig().set("flags.alerts-recipient", who);
                    plugin.saveConfig();
                    sender.sendMessage(ColorUtil.colorize(prefix
                            + "&aFlag alerts will now be sent to: &f" + who));
                } else {
                    // /anticheat punishments alerts  → set punishment mode to alert-only
                    setPunishMode("alert");
                    sender.sendMessage(ColorUtil.colorize(prefix
                            + "&aPunishment set to &bAlerts only&a. "
                            + "&7(Admins are notified but players are NOT kicked or banned.)"));
                }
            }

            case "rubberband" -> {
                setPunishMode("rubberband");
                sender.sendMessage(ColorUtil.colorize(prefix
                        + "&aPunishment set to &dRubberband&a. "
                        + "&7(Players are teleported back to their last safe position.)"));
            }

            default -> sendPunishmentStatus(sender, prefix);
        }
    }

    private void sendPunishmentStatus(CommandSender sender, String prefix) {
        String mode = plugin.getConfig().getString("punishment.mode", "temp");
        int days    = plugin.getConfig().getInt("ban.duration-days", 30);
        String display = switch (mode) {
            case "kick"       -> "&eKick only &7(no ban)";
            case "permanent"  -> "&4Permanent ban";
            case "alert"      -> "&bAlerts only &7(no action)";
            case "rubberband" -> "&dRubberband &7(lagback to last safe position)";
            default           -> "&cTemp ban &8(&f" + days + "d&8)";
        };
        String recipient = plugin.getConfig().getString("flags.alerts-recipient", "staff");
        sender.sendMessage(ColorUtil.colorize("&8--- &cPunishment Settings &8---"));
        sender.sendMessage(ColorUtil.colorize("&7Active mode:      " + display));
        sender.sendMessage(ColorUtil.colorize("&7Alert recipient:  &f" + recipient
                + " &8(&7/anticheat punishments alerts <all|staff|ops>&8)"));
        sender.sendMessage(ColorUtil.colorize("  &f/anticheat punishments kick               &7- Kick, no ban"));
        sender.sendMessage(ColorUtil.colorize("  &f/anticheat punishments ban 30d            &7- Temp ban (" + days + "d)"));
        sender.sendMessage(ColorUtil.colorize("  &f/anticheat punishments ban permanent      &7- Permanent ban"));
        sender.sendMessage(ColorUtil.colorize("  &f/anticheat punishments alerts             &7- Alert only, no action"));
        sender.sendMessage(ColorUtil.colorize("  &f/anticheat punishments rubberband         &7- Lagback to last safe pos"));
        sender.sendMessage(ColorUtil.colorize("  &f/anticheat punishments alerts <all|staff|ops> &7- Who gets alerts"));
    }

    private void setPunishMode(String mode) {
        plugin.getConfig().set("punishment.mode", mode);
        plugin.saveConfig();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // History
    // ─────────────────────────────────────────────────────────────────────────

    private void handleHistory(CommandSender sender, String name, String prefix) {
        UUID uuid = null;

        Player online = Bukkit.getPlayer(name);
        if (online != null) {
            uuid = online.getUniqueId();
        } else {
            @SuppressWarnings("deprecation")
            OfflinePlayer op = Bukkit.getOfflinePlayer(name);
            if (op != null && op.hasPlayedBefore()) uuid = op.getUniqueId();
        }
        if (uuid == null) uuid = plugin.getHistoryManager().findUUIDByName(name);

        if (uuid == null) {
            sender.sendMessage(ColorUtil.colorize(prefix + "&cPlayer &f" + name + " &cnot found."));
            return;
        }

        List<HistoryManager.BanRecord> records = plugin.getHistoryManager().getHistory(uuid);
        if (records.isEmpty()) {
            sender.sendMessage(ColorUtil.colorize(prefix + "&f" + name + " &7has no punishment history."));
            return;
        }

        sender.sendMessage(ColorUtil.colorize("&8--- &cPunishment History: &f" + name + " &8---"));
        sender.sendMessage(ColorUtil.colorize("&7Total: &f" + records.size()));
        for (int i = 0; i < records.size(); i++) {
            HistoryManager.BanRecord r = records.get(i);
            String typeColor = switch (r.type()) {
                case "KICK"          -> "&e";
                case "BAN_PERMANENT" -> "&4";
                default              -> "&c";
            };
            sender.sendMessage(ColorUtil.colorize(
                    "&8#" + (i + 1) + " &7" + r.date()
                    + "  &fCheck: &c" + r.check()
                    + "  &fPunishment: " + typeColor + r.duration()));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Unban
    // ─────────────────────────────────────────────────────────────────────────

    private void handleUnban(CommandSender sender, String name, String prefix) {
        boolean removedName = false, removedUUID = false, removedIP = false;

        BanList<?> nameBans = Bukkit.getBanList(BanList.Type.NAME);
        if (nameBans.isBanned(name)) { nameBans.pardon(name); removedName = true; }

        UUID uuid = plugin.getBanManager().getUUIDByName(name);
        if (uuid == null) {
            @SuppressWarnings("deprecation")
            OfflinePlayer op = Bukkit.getOfflinePlayer(name);
            if (op != null && op.hasPlayedBefore()) uuid = op.getUniqueId();
        }

        if (uuid != null) {
            if (plugin.getBanManager().removeUUIDBan(uuid)) { removedUUID = true; removedIP = true; }
            Player onlineP = Bukkit.getPlayer(uuid);
            if (onlineP != null && onlineP.getAddress() != null) {
                String liveIP = onlineP.getAddress().getAddress().getHostAddress();
                BanList<?> ipBans = Bukkit.getBanList(BanList.Type.IP);
                if (ipBans.isBanned(liveIP)) { ipBans.pardon(liveIP); removedIP = true; }
            }
        }

        if (removedName || removedUUID || removedIP) {
            StringBuilder detail = new StringBuilder();
            if (removedName) detail.append("name");
            if (removedUUID) detail.append(detail.length() > 0 ? " + " : "").append("UUID");
            if (removedIP)   detail.append(detail.length() > 0 ? " + " : "").append("IP");
            sender.sendMessage(ColorUtil.colorize(prefix + "&aUnbanned &f" + name
                    + " &8(&7" + detail + "&8)&a."));
            plugin.getLogger().info("[AntiCheat] " + sender.getName()
                    + " unbanned: " + name + " (" + detail + ")");
        } else {
            sender.sendMessage(ColorUtil.colorize(prefix + "&e" + name
                    + " &7does not have an active AntiCheat ban."));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Whitelist
    // ─────────────────────────────────────────────────────────────────────────

    private void handleWhitelist(CommandSender sender, String[] args, String prefix) {
        String sub = args[1].toLowerCase();

        if (sub.equals("list")) {
            var all = plugin.getWhitelistManager().getAll();
            if (all.isEmpty()) {
                sender.sendMessage(ColorUtil.colorize(prefix + "&7Whitelist is empty."));
            } else {
                sender.sendMessage(ColorUtil.colorize(prefix + "&7Whitelisted (" + all.size() + "):"));
                for (UUID uuid : all) {
                    Player online = Bukkit.getPlayer(uuid);
                    sender.sendMessage(ColorUtil.colorize("  &f"
                            + (online != null ? online.getName() : uuid.toString())));
                }
            }
            return;
        }

        if (args.length < 3) {
            sender.sendMessage(ColorUtil.colorize(prefix
                    + "&cUsage: /anticheat whitelist <add|remove> <player>"));
            return;
        }

        Player target = Bukkit.getPlayer(args[2]);
        switch (sub) {
            case "add" -> {
                if (target == null) {
                    sender.sendMessage(ColorUtil.colorize(prefix + "&cPlayer must be online to whitelist.")); return;
                }
                boolean added = plugin.getWhitelistManager().add(target.getUniqueId());
                sender.sendMessage(ColorUtil.colorize(prefix + (added
                        ? "&aAdded &f" + target.getName() + " &ato the bypass whitelist."
                        : "&e" + target.getName() + " is already whitelisted.")));
            }
            case "remove" -> {
                if (target == null) {
                    sender.sendMessage(ColorUtil.colorize(prefix + "&cPlayer must be online to remove.")); return;
                }
                boolean removed = plugin.getWhitelistManager().remove(target.getUniqueId());
                sender.sendMessage(ColorUtil.colorize(prefix + (removed
                        ? "&cRemoved &f" + target.getName() + " &cfrom the bypass whitelist."
                        : "&e" + target.getName() + " was not whitelisted.")));
            }
            default -> sender.sendMessage(ColorUtil.colorize(prefix + "&cUse add, remove, or list."));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Help
    // ─────────────────────────────────────────────────────────────────────────

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(ColorUtil.colorize("&8--- &cAntiCheat Commands &8---"));
        sender.sendMessage(ColorUtil.colorize("&f/anticheat reload                    &7- Reload config"));
        sender.sendMessage(ColorUtil.colorize("&f/anticheat status                    &7- Plugin status"));
        sender.sendMessage(ColorUtil.colorize("&f/anticheat punishments               &7- View / change punishment mode"));
        sender.sendMessage(ColorUtil.colorize("&f/anticheat history <player>          &7- Punishment history"));
        sender.sendMessage(ColorUtil.colorize("&f/anticheat unban <player>            &7- Remove all bans"));
        sender.sendMessage(ColorUtil.colorize("&f/anticheat whitelist add <player>    &7- Add to bypass whitelist"));
        sender.sendMessage(ColorUtil.colorize("&f/anticheat whitelist remove <player> &7- Remove from whitelist"));
        sender.sendMessage(ColorUtil.colorize("&f/anticheat whitelist list            &7- List whitelisted players"));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Tab complete
    // ─────────────────────────────────────────────────────────────────────────

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command,
                                      String alias, String[] args) {
        if (!sender.hasPermission("anticheat.admin")) return List.of();

        if (args.length == 1)
            return filter(List.of("reload", "status", "punishments", "history",
                    "unban", "whitelist"), args[0]);

        if (args.length == 2) return switch (args[0].toLowerCase()) {
            case "whitelist"   -> filter(List.of("add", "remove", "list"), args[1]);
            case "unban"       -> bannedNames(args[1]);
            case "history"     -> allKnownNames(args[1]);
            case "punishments" -> filter(List.of("kick", "ban", "alerts", "rubberband"), args[1]);
            default            -> List.of();
        };

        if (args.length == 3) {
            if (args[0].equalsIgnoreCase("whitelist"))   return onlineNames(args[2]);
            if (args[0].equalsIgnoreCase("punishments")) {
                if (args[1].equalsIgnoreCase("ban"))    return filter(List.of("30d", "permanent"), args[2]);
                if (args[1].equalsIgnoreCase("alerts")) return filter(List.of("all", "staff", "ops"), args[2]);
            }
        }
        return List.of();
    }

    private List<String> filter(List<String> list, String partial) {
        List<String> r = new ArrayList<>();
        for (String s : list)
            if (s.toLowerCase().startsWith(partial.toLowerCase())) r.add(s);
        return r;
    }

    private List<String> onlineNames(String partial) {
        List<String> r = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers())
            if (p.getName().toLowerCase().startsWith(partial.toLowerCase())) r.add(p.getName());
        return r;
    }

    private List<String> bannedNames(String partial) {
        List<String> r = new ArrayList<>();
        for (var e : Bukkit.getBanList(BanList.Type.NAME).getBanEntries()) {
            String t = e.getTarget();
            if (t.toLowerCase().startsWith(partial.toLowerCase())) r.add(t);
        }
        return r;
    }

    private List<String> allKnownNames(String partial) {
        List<String> r = new ArrayList<>(onlineNames(partial));
        for (var e : Bukkit.getBanList(BanList.Type.NAME).getBanEntries()) {
            String t = e.getTarget();
            if (t.toLowerCase().startsWith(partial.toLowerCase()) && !r.contains(t)) r.add(t);
        }
        return r;
    }
}

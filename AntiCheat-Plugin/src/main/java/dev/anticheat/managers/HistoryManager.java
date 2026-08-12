package dev.anticheat.managers;

import dev.anticheat.AntiCheatPlugin;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * HistoryManager — persists every punishment action and lets you query
 * the full history for any player by name or UUID.
 *
 * Storage: plugins/AntiCheat/ban-history.yml
 * Format per record:
 *   history.<uuid>.entries[]:
 *     - date: "2026-04-17 23:46:26"
 *       name: "ExecutionerV2"
 *       check: "Fly[ConsecUpTicks]"
 *       type: "BAN_30D" | "BAN_PERMANENT" | "KICK"
 *       duration: "30 days" | "Permanent" | "Kick (no ban)"
 */
public class HistoryManager {

    private final AntiCheatPlugin plugin;
    private final File            historyFile;
    private       YamlConfiguration cfg;

    private static final SimpleDateFormat DATE_FMT =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

    public HistoryManager(AntiCheatPlugin plugin) {
        this.plugin      = plugin;
        this.historyFile = new File(plugin.getDataFolder(), "ban-history.yml");
        load();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Record a punishment event
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Appends one record for this player.  Call from BanManager.executeBan().
     *
     * @param uuid      player UUID
     * @param name      player name at the time of punishment
     * @param check     check that triggered (e.g. "Fly[ConsecUpTicks]")
     * @param type      "BAN_30D", "BAN_PERMANENT", or "KICK"
     * @param duration  human-readable duration string
     */
    public void record(UUID uuid, String name, String check,
                       String type, String duration) {
        String key = "history." + uuid + ".entries";

        List<java.util.Map<?, ?>> entries = new ArrayList<>(
                cfg.getMapList(key));

        java.util.Map<String, String> entry = new java.util.LinkedHashMap<>();
        entry.put("date",     DATE_FMT.format(new Date()));
        entry.put("name",     name);
        entry.put("check",    check);
        entry.put("type",     type);
        entry.put("duration", duration);

        entries.add(entry);
        cfg.set(key, entries);
        save();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Query history
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Returns all punishment records for the given UUID, oldest first.
     * Each BanRecord is a plain data carrier.
     */
    public List<BanRecord> getHistory(UUID uuid) {
        List<BanRecord> records = new ArrayList<>();
        String key = "history." + uuid + ".entries";
        for (java.util.Map<?, ?> m : cfg.getMapList(key)) {
            records.add(new BanRecord(
                    str(m, "date"),
                    str(m, "name"),
                    str(m, "check"),
                    str(m, "type"),
                    str(m, "duration")
            ));
        }
        return records;
    }

    /**
     * Searches all stored entries for any that match the given player name
     * (case-insensitive) and returns the first UUID found.
     * Used by the history command when the player is offline.
     */
    public UUID findUUIDByName(String name) {
        if (!cfg.contains("history")) return null;
        var section = cfg.getConfigurationSection("history");
        if (section == null) return null;
        for (String key : section.getKeys(false)) {
            String entryKey = "history." + key + ".entries";
            for (java.util.Map<?, ?> m : cfg.getMapList(entryKey)) {
                String stored = str(m, "name");
                if (stored.equalsIgnoreCase(name)) {
                    try { return UUID.fromString(key); }
                    catch (IllegalArgumentException ignored) {}
                }
            }
        }
        return null;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Persistence
    // ─────────────────────────────────────────────────────────────────────────

    private void load() {
        if (!historyFile.exists()) {
            cfg = new YamlConfiguration();
            return;
        }
        cfg = YamlConfiguration.loadConfiguration(historyFile);
    }

    private void save() {
        try { cfg.save(historyFile); }
        catch (IOException e) {
            plugin.getLogger().warning("[AntiCheat] Failed to save ban-history.yml: "
                    + e.getMessage());
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────────

    private static String str(java.util.Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v != null ? v.toString() : "?";
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Data carrier
    // ─────────────────────────────────────────────────────────────────────────

    public record BanRecord(String date, String name, String check,
                            String type, String duration) {}
}

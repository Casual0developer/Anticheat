package dev.anticheat.listeners;

import dev.anticheat.AntiCheatPlugin;
import dev.anticheat.managers.BanManager;
import dev.anticheat.managers.ViolationManager;
import dev.anticheat.managers.WhitelistManager;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class BoatFlyListener implements Listener {

    private final AntiCheatPlugin plugin;
    private final BanManager bm;
    private final ViolationManager vm;
    private final WhitelistManager wm;

    private static class BoatState {
        int vl = 0;
        int airTicks = 0;
        int hoverTicks = 0;
        double prevY = Double.MIN_VALUE;
        double prevX = Double.MIN_VALUE;
        double prevZ = Double.MIN_VALUE;
    }

    private final Map<UUID, BoatState> state = new ConcurrentHashMap<>();
    private BukkitTask tickTask;

    private static final double MAX_UP_SPEED = 0.1;
    private static final double MAX_AIR_SPEED = 1.0;
    private static final int MAX_AIR_TICKS = 5;
    private static final int HOVER_TICKS = 3;
    private static final double HOVER_BAND = 0.02;
    private static final int BAN_VL = 2;

    public BoatFlyListener(AntiCheatPlugin plugin) {
        this.plugin = plugin;
        this.bm = plugin.getBanManager();
        this.vm = plugin.getViolationManager();
        this.wm = plugin.getWhitelistManager();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    private void tickAll() {
        Bukkit.getOnlinePlayers().parallelStream().forEach(this::checkPlayer);
    }

    private void checkPlayer(Player player) {
        UUID id = player.getUniqueId();
        if (!player.isInsideVehicle() || !(player.getVehicle() instanceof Boat)) {
            state.remove(id); return;
        }
        if (isExempt(player)) { state.remove(id); return; }

        BoatState s = state.computeIfAbsent(id, k -> new BoatState());
        Entity boat = player.getVehicle();
        Location loc = boat.getLocation();

        if (s.prevY == Double.MIN_VALUE) {
            s.prevY = loc.getY(); s.prevX = loc.getX(); s.prevZ = loc.getZ();
            return;
        }

        double deltaY = loc.getY() - s.prevY;
        double dx = loc.getX() - s.prevX;
        double dz = loc.getZ() - s.prevZ;
        double hSpeed = Math.sqrt(dx * dx + dz * dz);
        s.prevY = loc.getY(); s.prevX = loc.getX(); s.prevZ = loc.getZ();

        Block below = loc.clone().subtract(0.5, 0.1, 0).getBlock();
        boolean onGround = below.getType().isSolid()
            || below.getType() == Material.WATER || below.getType() == Material.LAVA
            || loc.getBlock().getType() == Material.WATER || loc.getBlock().getType() == Material.LAVA;

        if (onGround) { s.airTicks = 0; s.hoverTicks = 0; return; }
        s.airTicks++;

        if (deltaY > MAX_UP_SPEED) {
            flag(player, id, "BoatFly[Up] dY=" + fmt(deltaY));
        } else if (s.airTicks > MAX_AIR_TICKS) {
            flag(player, id, "BoatFly[Airborne] airTicks=" + s.airTicks);
        } else if (hSpeed > MAX_AIR_SPEED) {
            flag(player, id, "BoatFly[Speed] h=" + fmt(hSpeed));
        } else if (Math.abs(deltaY) < HOVER_BAND && s.airTicks > 1) {
            s.hoverTicks++;
            if (s.hoverTicks >= HOVER_TICKS) flag(player, id, "BoatFly[Hover] ticks=" + s.hoverTicks);
        } else {
            s.hoverTicks = 0;
        }
    }

    private void flag(Player player, UUID id, String reason) {
        BoatState s = state.get(id);
        if (s == null) return;
        s.vl++;
        debugLog(player, reason + " vl=" + s.vl + "/" + BAN_VL);
        if (s.vl >= BAN_VL) { state.remove(id); bm.banPlayer(player, reason); }
    }

    private boolean isExempt(Player player) {
        GameMode gm = player.getGameMode();
        return player.hasPermission("anticheat.bypass")
                || wm.isWhitelisted(player.getUniqueId())
                || gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR
                || player.isDead()
                || vm.hasJoinGrace(player.getUniqueId())
                || vm.hasTeleportGrace(player.getUniqueId());
    }

    public void removePlayer(UUID id) { state.remove(id); }

    private void debugLog(Player player, String msg) {
        if (plugin.getConfig().getBoolean("debug.enabled", false)) {
            plugin.getLogger().info("[DEBUG][BoatFly] " + player.getName() + " » " + msg);
        }
    }

    private String fmt(double d) { return String.format("%.4f", d); }
}

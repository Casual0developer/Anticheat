package dev.anticheat.listeners;

import dev.anticheat.AntiCheatPlugin;
import dev.anticheat.managers.BanManager;
import dev.anticheat.managers.ViolationManager;
import dev.anticheat.managers.WhitelistManager;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ElytraFlightListener implements Listener {

    private final AntiCheatPlugin plugin;
    private final BanManager bm;
    private final ViolationManager vm;
    private final WhitelistManager wm;

    private static class ElytraSim {
        int vl = 0;
        boolean wasGliding = false;
        int glideTicks = 0;
        long lastFireworkMs = 0;

        double simX, simY, simZ;
        double simVelX, simVelY, simVelZ;
        boolean simActive = false;
        int simTicks = 0;

        double windowSimDescent = 0;
        double windowActualDescent = 0;
        double windowSimHorizontal = 0;
        double windowActualHorizontal = 0;

        double prevActualY = Double.MIN_VALUE;
        double prevActualX = Double.MIN_VALUE;
        double prevActualZ = Double.MIN_VALUE;

        int noDescentTicks = 0;
        int superSpeedTicks = 0;
        double totalSpeed = 0;
        double maxSpeed = 0;
        int speedTicks = 0;

        int postBoostTicks = 0;
        double boostAltitudeGain = 0;
        boolean wasBoosting = false;
        int highAltitudeGrace = 0;
        double glideStartY = Double.MIN_VALUE;
        double totalFallBeforeGlide = 0;
        double prevYBeforeGlide = Double.MIN_VALUE;
        boolean wasOnGroundBeforeGlide = true;
        int airTicks = 0;
        int packetElytraVL = 0;
        boolean glideEverStarted = false;
    }

    private final Map<UUID, ElytraSim> state = new ConcurrentHashMap<>();
    private BukkitTask tickTask;

    private static final double GRAVITY = 0.04;
    private static final double DRAG = 0.995;
    private static final double VERTICAL_DRAG = 0.98;
    private static final double MAX_FALL_SPEED = 3.0;
    private static final int BAN_VL = 3;

    public ElytraFlightListener(AntiCheatPlugin plugin) {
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
        if (isExempt(player)) { state.remove(id); return; }

        ElytraSim s = state.computeIfAbsent(id, k -> new ElytraSim());
        boolean isGliding = player.isGliding();
        Location loc = player.getLocation();

        if (!isGliding) {
            trackPreGlideFall(player, s);
            if (player.isOnGround()) {
                s.glideEverStarted = false;
                s.packetElytraVL = Math.max(0, s.packetElytraVL - 1);
            }
        }

        if (isGliding && !s.wasGliding) {
            checkPacketElytra(s, loc, player, id);
            startSimulation(s, loc);
        }

        if (isGliding && s.simActive) {
            s.glideTicks++;
            tickSimulation(s, loc, player);
            runChecks(s, loc, player, id);
        } else if (!isGliding) {
            if (!player.isOnGround()) {
                s.airTicks++;
            } else {
                s.airTicks = 0;
            }
            s.simActive = false;
            s.glideTicks = 0;
            s.noDescentTicks = 0;
            s.superSpeedTicks = 0;
            s.speedTicks = 0;
            s.totalSpeed = 0;
            s.maxSpeed = 0;
            s.postBoostTicks = 0;
            s.boostAltitudeGain = 0;
        }

        s.wasGliding = isGliding;
    }

    private void trackPreGlideFall(Player player, ElytraSim s) {
        double y = player.getLocation().getY();

        if (player.isOnGround()) {
            s.wasOnGroundBeforeGlide = true;
            s.prevYBeforeGlide = y;
            return;
        }

        if (s.wasOnGroundBeforeGlide) {
            s.prevYBeforeGlide = y;
            s.wasOnGroundBeforeGlide = false;
        }

        if (s.prevYBeforeGlide != Double.MIN_VALUE && y < s.prevYBeforeGlide - 0.1) {
            s.totalFallBeforeGlide += (s.prevYBeforeGlide - y);
        }
        s.prevYBeforeGlide = y;
    }

    private void checkPacketElytra(ElytraSim s, Location loc, Player player, UUID id) {
        boolean legitStart = s.totalFallBeforeGlide >= 3.0
            || loc.getY() > 120
            || (System.currentTimeMillis() - s.lastFireworkMs < 1000)
            || player.getFallDistance() > 0.5
            || (!player.isOnGround() && s.airTicks > 2);

        if (!legitStart) {
            s.packetElytraVL++;
            debugLog(player, "ElytraPacket — launched without falling! "
                    + "fallBefore=" + fmt(s.totalFallBeforeGlide) + "b y=" + fmt(loc.getY())
                    + " fallDist=" + fmt(player.getFallDistance())
                    + " vl=" + s.packetElytraVL + "/3");
            if (s.packetElytraVL >= 3) {
                flag(player, id, "ElytraPacket launched without fall (fall=" + fmt(s.totalFallBeforeGlide) + "b)");
                s.packetElytraVL = 0;
            }
        } else {
            s.packetElytraVL = Math.max(0, s.packetElytraVL - 1);
        }

        s.totalFallBeforeGlide = 0;
        s.prevYBeforeGlide = Double.MIN_VALUE;
        s.wasOnGroundBeforeGlide = true;
    }

    private void startSimulation(ElytraSim s, Location loc) {
        s.simX = loc.getX();
        s.simY = loc.getY();
        s.simZ = loc.getZ();
        s.prevActualY = loc.getY();
        s.prevActualX = loc.getX();
        s.prevActualZ = loc.getZ();

        float yaw = loc.getYaw();
        float pitch = loc.getPitch();
        double pitchRad = Math.toRadians(pitch);
        double yawRad = Math.toRadians(yaw);

        double speed = 0.45;
        s.simVelX = -Math.sin(yawRad) * Math.cos(pitchRad) * speed;
        s.simVelZ = Math.cos(yawRad) * Math.cos(pitchRad) * speed;
        s.simVelY = -Math.sin(pitchRad) * speed * 0.6;

        s.simActive = true;
        s.simTicks = 0;
        s.glideTicks = 0;
        s.windowSimDescent = 0;
        s.windowActualDescent = 0;
        s.windowSimHorizontal = 0;
        s.windowActualHorizontal = 0;
        s.noDescentTicks = 0;
        s.superSpeedTicks = 0;
        s.totalSpeed = 0;
        s.maxSpeed = 0;
        s.postBoostTicks = 0;
        s.boostAltitudeGain = 0;
        s.wasBoosting = false;
        s.glideStartY = loc.getY();
        s.highAltitudeGrace = loc.getY() > 150 ? 100 : (loc.getY() > 100 ? 60 : 0);
    }

    private void tickSimulation(ElytraSim s, Location loc, Player player) {
        s.simTicks++;

        boolean hasFirework = System.currentTimeMillis() - s.lastFireworkMs < 3000;

        if (hasFirework) {
            double boostFactor = 1.12;
            s.simVelX *= boostFactor;
            s.simVelZ *= boostFactor;
            s.simVelY = Math.min(s.simVelY + 0.35, 1.0);
            s.wasBoosting = true;
            s.boostAltitudeGain += Math.max(0, s.simVelY);
        } else if (s.wasBoosting) {
            s.postBoostTicks = 60;
            s.wasBoosting = false;
        }

        s.simVelY -= GRAVITY;
        s.simVelX *= DRAG;
        s.simVelZ *= DRAG;
        s.simVelY *= VERTICAL_DRAG;

        if (s.simVelY < -MAX_FALL_SPEED) s.simVelY = -MAX_FALL_SPEED;

        s.simX += s.simVelX;
        s.simY += s.simVelY;
        s.simZ += s.simVelZ;

        double simHSpeed = Math.sqrt(s.simVelX * s.simVelX + s.simVelZ * s.simVelZ);

        double actualDeltaY = loc.getY() - s.prevActualY;
        double actualDeltaX = loc.getX() - s.prevActualX;
        double actualDeltaZ = loc.getZ() - s.prevActualZ;
        s.prevActualY = loc.getY();
        s.prevActualX = loc.getX();
        s.prevActualZ = loc.getZ();

        double actualHSpeed = Math.sqrt(actualDeltaX * actualDeltaX + actualDeltaZ * actualDeltaZ);

        if (s.simVelY < 0) s.windowSimDescent += Math.abs(s.simVelY);
        s.windowSimHorizontal += simHSpeed;

        if (actualDeltaY < 0) s.windowActualDescent += Math.abs(actualDeltaY);
        s.windowActualHorizontal += actualHSpeed;

        s.totalSpeed += actualHSpeed;
        s.speedTicks++;
        if (actualHSpeed > s.maxSpeed) s.maxSpeed = actualHSpeed;

        boolean inCobweb = isInCobweb(player);

        if (inCobweb) {
            s.noDescentTicks = 0;
            s.superSpeedTicks = 0;
        } else {
            if (Math.abs(actualDeltaY) < 0.005 && simHSpeed > 0.1) {
                s.noDescentTicks++;
            } else {
                s.noDescentTicks = Math.max(0, s.noDescentTicks - 1);
            }

            if (actualHSpeed > 0.8 && Math.abs(actualDeltaY) < 0.1) {
                s.superSpeedTicks++;
            } else {
                s.superSpeedTicks = Math.max(0, s.superSpeedTicks - 2);
            }
        }

        if (s.postBoostTicks > 0) s.postBoostTicks--;

        if (s.simTicks >= 10) {
            s.simTicks = 0;
            s.windowSimDescent = 0;
            s.windowActualDescent = 0;
            s.windowSimHorizontal = 0;
            s.windowActualHorizontal = 0;
        }
    }

    private void runChecks(ElytraSim s, Location loc, Player player, UUID id) {
        boolean hasFirework = System.currentTimeMillis() - s.lastFireworkMs < 3000;
        boolean postBoost = s.postBoostTicks > 0;
        boolean highAltGrace = s.highAltitudeGrace > 0;
        if (s.highAltitudeGrace > 0) s.highAltitudeGrace--;

        if (!hasFirework && !postBoost && !highAltGrace && !isInCobweb(player) && s.glideTicks > 10) {
            double simScore = s.windowSimDescent + s.windowSimHorizontal;
            double actualScore = s.windowActualDescent + s.windowActualHorizontal;

            if (actualScore > simScore * 2.0 && actualScore > 5.0) {
                double ratio = actualScore / Math.max(simScore, 0.01);
                if (ratio > 3.0) {
                    flag(player, id, "ElytraFlight[Sim] ratio=" + fmt(ratio));
                    return;
                }
            }
        }

        if (!hasFirework && !highAltGrace && !isInCobweb(player) && s.glideTicks > 20) {
            if (s.noDescentTicks > 30) {
                flag(player, id, "ElytraFlight[Hover] ticks=" + s.noDescentTicks);
                s.noDescentTicks = 0;
                return;
            }

            if (s.superSpeedTicks > 20) {
                flag(player, id, "ElytraFlight[SuperSpeed] ticks=" + s.superSpeedTicks + " max=" + fmt(s.maxSpeed));
                s.superSpeedTicks = 0;
                return;
            }
        }

        if (s.speedTicks >= 30) {
            double avgSpeed = s.totalSpeed / s.speedTicks;
            if (avgSpeed > 0.85 && s.maxSpeed > 2.0 && !hasFirework && !highAltGrace && !isInCobweb(player)) {
                flag(player, id, "ElytraFlight[AvgSpeed] avg=" + fmt(avgSpeed) + " max=" + fmt(s.maxSpeed));
            }
            s.speedTicks = 0;
            s.totalSpeed = 0;
            s.maxSpeed = 0;
        }
    }

    private void flag(Player player, UUID id, String reason) {
        ElytraSim s = state.get(id);
        if (s == null) return;
        s.vl++;
        debugLog(player, reason + " vl=" + s.vl + "/" + BAN_VL);
        if (s.vl >= BAN_VL) {
            state.remove(id);
            bm.banPlayer(player, reason);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onFirework(PlayerInteractEvent event) {
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_AIR
            && event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return;
        if (!event.getPlayer().isGliding()) return;
        ElytraSim s = state.computeIfAbsent(event.getPlayer().getUniqueId(), k -> new ElytraSim());
        s.lastFireworkMs = System.currentTimeMillis();
    }

    private boolean isInCobweb(Player player) {
        var block = player.getLocation().getBlock().getType();
        var blockAbove = player.getLocation().clone().add(0, 1, 0).getBlock().getType();
        return block == org.bukkit.Material.COBWEB || blockAbove == org.bukkit.Material.COBWEB;
    }

    private boolean isExempt(Player player) {
        GameMode gm = player.getGameMode();
        return player.hasPermission("anticheat.bypass")
                || wm.isWhitelisted(player.getUniqueId())
                || gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR
                || player.isDead() || player.isInsideVehicle()
                || vm.hasJoinGrace(player.getUniqueId());
    }

    public void removePlayer(UUID id) { state.remove(id); }

    private void debugLog(Player player, String msg) {
        if (plugin.getConfig().getBoolean("debug.enabled", false)) {
            plugin.getLogger().info("[DEBUG][ElytraFlight] " + player.getName() + " » " + msg);
        }
    }

    private String fmt(double d) { return String.format("%.2f", d); }
}

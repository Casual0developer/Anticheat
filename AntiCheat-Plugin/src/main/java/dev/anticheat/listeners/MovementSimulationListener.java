package dev.anticheat.listeners;

import dev.anticheat.AntiCheatPlugin;
import dev.anticheat.managers.BanManager;
import dev.anticheat.managers.ViolationManager;
import dev.anticheat.managers.WhitelistManager;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class MovementSimulationListener implements Listener {

    private final AntiCheatPlugin plugin;
    private final BanManager bm;
    private final ViolationManager vm;
    private final WhitelistManager wm;

    private static class MoveState {
        int vl = 0;
        int stepVL = 0;
        int spiderVL = 0;

        double prevY = Double.MIN_VALUE;
        boolean prevOnGround = true;
        int airTicks = 0;
        double groundY = Double.MIN_VALUE;
        int jumpGrace = 0;
        double lastGroundY = Double.MIN_VALUE;
        int stepHeight = 0;
        boolean wasStepping = false;
        int climbTicks = 0;
        double verticalStack = 0;
        int consistentClimb = 0;
        int slimeBounceTicks = 0;

        // Grace period (in ticks) after leaving the ground via a legitimate jump.
        // Spider checks are suppressed while this is > 0, preventing false flags
        // when a player jumps next to a tall wall (the wall makes isAgainstWall()
        // true even though the upward motion is from vanilla jump physics).
        int jumpGraceTicks = 0;

        // Cumulative Y gained since the last ground contact, used to distinguish
        // a normal jump arc (≤ ~1.25 b) from a genuine spider-climb.
        double totalAirRise = 0;

        // How many consecutive ticks the server has reported onGround == true.
        // Bukkit's isOnGround() occasionally flickers false for one tick on flat
        // ground, which would silently increment airTicks.  We require this to
        // be < 3 before Spider[Fast] can treat the player as genuinely airborne,
        // so standing/walking next to a wall never satisfies the check.
        int groundedTicks = 0;
    }

    private final Map<UUID, MoveState> state = new ConcurrentHashMap<>();

    private static final int BAN_VL = 2;

    public MovementSimulationListener(AntiCheatPlugin plugin) {
        this.plugin = plugin;
        this.bm = plugin.getBanManager();
        this.vm = plugin.getViolationManager();
        this.wm = plugin.getWhitelistManager();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();

        if (isExempt(player)) { state.remove(id); return; }

        Location to = event.getTo();
        Location from = event.getFrom();
        if (to == null || from == null) return;

        MoveState s = state.computeIfAbsent(id, k -> new MoveState());

        double deltaY = to.getY() - from.getY();
        double deltaX = to.getX() - from.getX();
        double deltaZ = to.getZ() - from.getZ();
        double hSpeed = Math.sqrt(deltaX * deltaX + deltaZ * deltaZ);
        boolean onGround = player.isOnGround();

        if (s.prevY == Double.MIN_VALUE) {
            s.prevY = from.getY();
            s.prevOnGround = onGround;
            s.groundY = from.getY();
            s.lastGroundY = from.getY();
            return;
        }

        if (onGround && !s.prevOnGround) {
            // Just landed — reset all climb state so a mid-air accumulation that
            // crossed the 3-tick threshold cannot bleed into the next jump.
            s.groundY = to.getY();
            s.airTicks = 0;
            s.stepHeight = 0;
            s.climbTicks = 0;
            s.verticalStack = 0;
            s.consistentClimb = 0;
            s.totalAirRise = 0;
            s.groundedTicks = 1;
            // Brief grace so the first couple of ticks after landing (where the
            // player may still register as "against wall") are not counted.
            s.jumpGraceTicks = Math.max(s.jumpGraceTicks, 2);
        } else if (onGround) {
            s.airTicks = 0;
            s.totalAirRise = 0;
            s.groundedTicks++;
            if (s.jumpGraceTicks > 0) s.jumpGraceTicks--;
        } else {
            // First tick off the ground → begin a jump-grace window.
            // 10 ticks covers the entire rising phase of a max-height vanilla jump
            // (~0.42 + 0.35 + 0.28 + … ≈ 1.25 b over ~6–7 ticks), with margin.
            if (s.prevOnGround) {
                s.jumpGraceTicks = 10;
                s.totalAirRise = 0;
            }
            s.groundedTicks = 0;
            s.airTicks++;
            if (deltaY > 0) s.totalAirRise += deltaY;
            if (s.jumpGraceTicks > 0) s.jumpGraceTicks--;
        }

        if (onGround && deltaY > 0.001) {
            double yGain = to.getY() - s.lastGroundY;
            if (yGain > 0.08 && yGain < 1.5 && hSpeed > 0.05) {
                s.stepVL++;
                debugLog(player, "Step height=" + String.format("%.3f", yGain)
                        + " hSpeed=" + String.format("%.3f", hSpeed)
                        + " vl=" + s.stepVL + "/" + BAN_VL);
                if (s.stepVL >= BAN_VL) {
                    flag(player, id, "Step walked up " + String.format("%.3f", yGain) + "b without jumping");
                    s.stepVL = 0;
                }
            } else {
                s.stepVL = Math.max(0, s.stepVL - 1);
            }
            s.lastGroundY = to.getY();
        }

        if (isOnSlimeBlock(player) && deltaY > 0) {
            s.slimeBounceTicks = 10;
        }
        if (s.slimeBounceTicks > 0) s.slimeBounceTicks--;

        // --- Spider (slow) check ---
        // Skip entirely while inside a jump-grace window or while totalAirRise
        // is still within the vanilla jump envelope (~1.26 b).  This prevents
        // a player who jumps next to a tall wall from being flagged because
        // isAgainstWall() is true throughout the entire legitimate jump arc.
        if (!onGround && deltaY > 0.001 && hSpeed < 0.08 && !isInClimbable(player)
                && !isOnSlimeBlock(player) && s.slimeBounceTicks == 0
                && s.jumpGraceTicks == 0 && s.totalAirRise > 1.30) {
            boolean againstWall = isAgainstWall(player);

            if (againstWall && !s.prevOnGround) {
                s.climbTicks++;
                s.verticalStack += deltaY;
                if (s.climbTicks >= 3) {
                    s.spiderVL++;
                    debugLog(player, "Spider climb=" + s.climbTicks + "ticks total="
                            + String.format("%.3f", s.verticalStack) + "b vl=" + s.spiderVL + "/" + BAN_VL);
                    if (s.spiderVL >= BAN_VL) {
                        flag(player, id, "Spider climbed " + String.format("%.3f", s.verticalStack) + "b vertically");
                        s.spiderVL = 0;
                    }
                    s.climbTicks = 0;
                    s.verticalStack = 0;
                }
            } else if (!againstWall || s.prevOnGround) {
                s.climbTicks = Math.max(0, s.climbTicks - 2);
                s.verticalStack = 0;
            }
        } else if (deltaY <= 0.001 || s.jumpGraceTicks > 0) {
            // Decaying: also drain during grace so stale counts don't linger.
            s.climbTicks = Math.max(0, s.climbTicks - 2);
            s.verticalStack = 0;
        }

        // --- Spider[Fast] check ---
        // Same grace conditions as the slow check.  airTicks > 8 already rules
        // out most jump scenarios, but combining it with jumpGraceTicks == 0,
        // totalAirRise > 1.30, and groundedTicks == 0 (player left the ground
        // this air-phase, not a Bukkit isOnGround() flicker while standing)
        // prevents false flags when standing next to 1/2/3-block structures.
        if (deltaY > 0.1 && !onGround && !isInClimbable(player) && hSpeed < 0.08
                && isAgainstWall(player) && s.airTicks > 8 && s.slimeBounceTicks == 0
                && s.jumpGraceTicks == 0 && s.totalAirRise > 1.30 && s.groundedTicks == 0) {
            s.consistentClimb++;
            if (s.consistentClimb >= 3) {
                s.spiderVL++;
                debugLog(player, "Spider[Fast] dY=" + String.format("%.3f", deltaY)
                        + " climb=" + s.consistentClimb + " vl=" + s.spiderVL + "/" + BAN_VL);
                if (s.spiderVL >= BAN_VL) {
                    flag(player, id, "Spider[Fast] fast vertical climb");
                    s.spiderVL = 0;
                }
                s.consistentClimb = 0;
            }
        } else {
            s.consistentClimb = Math.max(0, s.consistentClimb - 1);
        }

        if (onGround) {
            s.lastGroundY = to.getY();
        }

        s.prevY = to.getY();
        s.prevOnGround = onGround;
    }

    private boolean isOnSlimeBlock(Player player) {
        Location loc = player.getLocation();
        for (double dy = -0.1; dy >= -1.5; dy -= 0.3) {
            if (loc.clone().add(0, dy, 0).getBlock().getType() == Material.SLIME_BLOCK) {
                return true;
            }
        }
        return false;
    }

    private boolean isAgainstWall(Player player) {
        Location loc = player.getLocation();
        double px = loc.getX(), py = loc.getY(), pz = loc.getZ();

        // Player hitbox is 0.6 wide; the edge of the player is 0.3 from centre.
        // We probe at 0.31 + 0.69 = 1.0 block away from centre in each cardinal
        // direction so that only blocks the player is genuinely pressed against
        // register as "wall".  Using exactly floor(centre ± 1) is too coarse —
        // it catches blocks one full block away that the player can never touch.
        //
        // Height: scan only 0.1 – 1.7 b (feet to just below head-top).
        // This deliberately excludes h = 0 (floor/step blocks) and anything
        // above head height (ceilings, 3-block roofs), which are not climbable
        // surfaces and were causing false Spider[Fast] flags.
        double[] offsets = {0.31, 0.65}; // two radial samples per direction
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        for (int[] d : dirs) {
            for (double r : offsets) {
                double bx = px + d[0] * r;
                double bz = pz + d[1] * r;
                // Check at knee (0.3) and chest (1.2) height — two samples that
                // cover the body without touching the floor or the ceiling zone.
                for (double h : new double[]{0.3, 1.2}) {
                    Block b = loc.getWorld().getBlockAt(
                            (int) Math.floor(bx),
                            (int) Math.floor(py + h),
                            (int) Math.floor(bz));
                    if (b.getType().isSolid()) return true;
                }
            }
        }
        return false;
    }

    private boolean isInClimbable(Player player) {
        var block = player.getLocation().getBlock().getType();
        if (block == Material.LADDER || block == Material.VINE || block == Material.SCAFFOLDING) return true;
        if (block.name().contains("VINES") || block.name().contains("KELP")) return true;
        if (block.name().contains("WEEPING") || block.name().contains("TWISTING")) return true;
        if (block.name().contains("CAVE")) return true;
        var below = player.getLocation().clone().add(0, -0.5, 0).getBlock().getType();
        return below == Material.LADDER || below == Material.VINE;
    }

    private void flag(Player player, UUID id, String reason) {
        MoveState s = state.get(id);
        if (s == null) return;
        s.vl++;
        debugLog(player, reason + " vl=" + s.vl + "/" + BAN_VL);
        if (s.vl >= BAN_VL) {
            state.remove(id);
            bm.banPlayer(player, reason);
        }
    }

    private boolean isExempt(Player player) {
        GameMode gm = player.getGameMode();
        return player.hasPermission("anticheat.bypass")
                || wm.isWhitelisted(player.getUniqueId())
                || gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR
                || player.isDead() || player.isInsideVehicle()
                || player.isFlying() || player.isGliding()
                || player.isClimbing() || player.isSwimming()
                || player.isInWater() || isInClimbable(player)
                || vm.hasJoinGrace(player.getUniqueId());
    }

    public void removePlayer(UUID id) { state.remove(id); }

    private void debugLog(Player player, String msg) {
        if (plugin.getConfig().getBoolean("debug.enabled", false)) {
            plugin.getLogger().info("[DEBUG][MoveSim] " + player.getName() + " » " + msg);
        }
    }
}
package dev.anticheat.listeners;

import dev.anticheat.AntiCheatPlugin;
import dev.anticheat.managers.BanManager;
import dev.anticheat.managers.ViolationManager;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Detects illegal horizontal movement speed (Speed/Velocity hacks).
 *
 * ── False-positive prevention ────────────────────────────────────────────────
 *
 * Swiftness (Speed potion)
 *   Each potion level raises the cap by PER_LEVEL (0.065 b/t).
 *
 * Sprint-jumping
 *   While airborne the cap gains an extra AIR_ADD (0.22 b/t) to cover the
 *   horizontal momentum burst at jump-launch.  A legit sprint-jump peaks at
 *   ~0.46 b/t (no potion) / ~0.64 b/t (Speed II); the caps sit above those.
 *
 * Consecutive-tick requirement (FAST_TICKS = 3)
 *   VL only increments when the player exceeds the cap for 3 consecutive ticks.
 *   Legitimate brief peaks (jump launch, knockback landing, slime bounce) last
 *   1-2 ticks and are silently ignored.  A speed hacker is consistently fast.
 *
 * Dolphins Grace
 *   Adds DOLPHIN_ADD (0.35 b/t) to the cap while the effect is active.
 *
 * Soul Sand / Soul Speed
 *   Soul sand slows players to ~40 % of walk speed — they never trigger the
 *   check.  Soul Speed III on soul sand reaches ~0.25 b/t, still under BASE.
 *
 * Ice / Packed Ice / Blue Ice / Frosted Ice
 *   Fully exempt.  Friction-less surfaces allow arbitrary horizontal speed
 *   build-up that is impossible to distinguish from hacks per-tick.
 *
 * Slime blocks
 *   Fully exempt.  Slime bounces can impart significant horizontal momentum.
 *
 * Boats / Minecarts / Horses / all vehicles
 *   Exempt via player.isInsideVehicle().
 *
 * Elytra
 *   Exempt via player.isGliding().
 *
 * Water (swimming / Dolphins Grace in water)
 *   Exempt via player.isInWater() + player.isSwimming().
 *
 * Arrows / Knockback
 *   Covered by the damage-grace period set in PlayerStateListener.onDamage and
 *   the improved onVelocity handler that checks both vertical AND horizontal
 *   velocity magnitude.
 *
 * Riptide trident
 *   Covered by the PlayerRiptideEvent grace in PlayerStateListener.
 *
 * Wind charges (1.21 knockback projectile)
 *   Covered by PlayerStateListener.onVelocity (velocity magnitude check).
 *
 * Teleports / joins
 *   Covered by teleport-grace and join-grace.
 *
 * Server / client lag spikes
 *   Detected via wall-clock gap between consecutive move events (LAG_MS = 200).
 *   Grace is skipped; position state is refreshed so the next tick starts clean.
 */
public class SpeedListener implements Listener {

    private final AntiCheatPlugin plugin;
    private final ViolationManager vm;
    private final BanManager       bm;

    /** Previous X coordinate used to compute per-tick horizontal displacement. */
    private final Map<UUID, Double>  prevX      = new HashMap<>();
    /** Previous Z coordinate. */
    private final Map<UUID, Double>  prevZ      = new HashMap<>();
    /**
     * Consecutive ticks the player has been above the speed cap.
     * VL only increments when this reaches FAST_TICKS.
     */
    private final Map<UUID, Integer> fastTicks  = new HashMap<>();
    /** Wall-clock time of the last processed move event (for lag detection). */
    private final Map<UUID, Long>    lastMoveMs = new HashMap<>();

    // ── Speed cap constants ──────────────────────────────────────────────────

    /**
     * Base cap: covers vanilla sprint speed (0.281 b/t) with ~7 % buffer.
     * Applied regardless of whether the player is actually sprinting so that
     * brief non-sprint speed bursts (step up, knockback resolution) don't flag.
     */
    private static final double BASE       = 0.300;

    /** Added to the cap for each Speed-potion level (Level I = 1, II = 2 …). */
    private static final double PER_LEVEL  = 0.065;

    /**
     * Extra cap headroom while the player is airborne.
     * Sprint-jump horizontal peak: ~0.46 b/t (no potion).
     * With AIR_ADD = 0.22 the no-potion air cap is 0.57 b/t — safe buffer.
     */
    private static final double AIR_ADD    = 0.220;

    /** Extra cap when Dolphins Grace is active (fast swimming / surface dash). */
    private static final double DOLPHIN    = 0.350;

    /** Global jitter/rounding tolerance added on top of everything. */
    private static final double TOLERANCE  = 0.050;

    /**
     * Number of consecutive ticks above the cap before VL increments.
     * Keeps single-event false positives (knockback, jump peak) from ever
     * adding VL.
     */
    private static final int FAST_TICKS = 3;

    /**
     * Wall-clock gap (ms) that signals a server or client lag spike.
     * 200 ms = 4 server ticks at 20 TPS.
     */
    private static final long LAG_MS = 200;

    public SpeedListener(AntiCheatPlugin plugin) {
        this.plugin = plugin;
        this.vm     = plugin.getViolationManager();
        this.bm     = plugin.getBanManager();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Main check
    // ─────────────────────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID   id     = player.getUniqueId();

        if (isExempt(player)) {
            // Keep position current so we don't get a false delta after exemption ends
            Location loc = player.getLocation();
            prevX.put(id, loc.getX());
            prevZ.put(id, loc.getZ());
            fastTicks.remove(id);
            return;
        }

        Location to = event.getTo();
        if (to == null) return;

        // ── Lag-spike guard ──────────────────────────────────────────────────
        // If the gap since the last event is larger than LAG_MS the server was
        // lagging; one event may represent several ticks of movement.
        long nowMs  = System.currentTimeMillis();
        Long prevMs = lastMoveMs.put(id, nowMs);
        if (prevMs != null && (nowMs - prevMs) > LAG_MS) {
            prevX.put(id, to.getX());
            prevZ.put(id, to.getZ());
            fastTicks.remove(id);
            return;
        }

        Double px = prevX.get(id);
        Double pz = prevZ.get(id);
        prevX.put(id, to.getX());
        prevZ.put(id, to.getZ());
        if (px == null || pz == null) return;

        // ── Grace periods ────────────────────────────────────────────────────
        if (vm.hasDamageGrace(id)
                || vm.hasTeleportGrace(id)
                || vm.hasJoinGrace(id)
                || vm.hasJumpGrace(id)) {
            fastTicks.remove(id);
            return;
        }

        // ── Compute horizontal speed ─────────────────────────────────────────
        double dx    = to.getX() - px;
        double dz    = to.getZ() - pz;
        double speed = Math.sqrt(dx * dx + dz * dz);

        // Head-rotation-only events produce no XZ displacement — skip them.
        if (speed < 0.005) {
            fastTicks.remove(id);
            return;
        }

        double max = computeMaxSpeed(player, to);

        if (speed > max) {
            int ft = fastTicks.getOrDefault(id, 0) + 1;
            fastTicks.put(id, ft);
            debugLog(player, String.format("above cap spd=%.4f max=%.4f fastTick=%d/%d",
                    speed, max, ft, FAST_TICKS));
            if (ft >= FAST_TICKS) {
                flag(player, id,
                     String.format("Speed[Fast] spd=%.3f max=%.3f", speed, max));
            }
        } else {
            fastTicks.remove(id); // clean tick resets the streak
        }

        if (isInCobweb(player) && speed > 0.08) {
            flag(player, id, String.format("Speed[Web] spd=%.3f in cobweb", speed));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Max-speed calculation
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Returns the maximum allowed horizontal blocks-per-tick for this player
     * given their current active effects and state.
     */
    private double computeMaxSpeed(Player player, Location to) {
        double max = BASE;

        // ── Swiftness / Speed potion ─────────────────────────────────────────
        // Vanilla formula: each level multiplies walk speed by (1 + 0.2 × level).
        // We add PER_LEVEL per level instead of multiplying to keep the maths
        // simple and avoid compounding errors with the base.
        if (player.hasPotionEffect(PotionEffectType.SPEED)) {
            int level = player.getPotionEffect(PotionEffectType.SPEED).getAmplifier() + 1;
            max += level * PER_LEVEL;
        }

        // ── Sprint-jump air momentum ─────────────────────────────────────────
        // When a player is airborne they carry the jump-launch velocity which
        // can significantly exceed ground sprint speed.
        if (!player.isOnGround()) {
            max += AIR_ADD;
        }

        // ── Dolphins Grace ───────────────────────────────────────────────────
        // This effect dramatically increases swim speed (and surface speed).
        if (player.hasPotionEffect(PotionEffectType.DOLPHINS_GRACE)) {
            max += DOLPHIN;
        }

        // Soul sand / soul soil: handled by isExempt() → isOnSoulBlock().
        // Players on those blocks are fully exempt so we never reach this
        // method for them — no cap adjustment needed here.

        return max + TOLERANCE;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Exemption rules
    // ─────────────────────────────────────────────────────────────────────────

    private boolean isExempt(Player player) {
        GameMode gm = player.getGameMode();
        if (player.hasPermission("anticheat.bypass"))                          return true;
        if (plugin.getWhitelistManager().isWhitelisted(player.getUniqueId())) return true;
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR)               return true;
        if (player.getAllowFlight() || player.isFlying())                       return true;
        if (player.isDead())                                                    return true;
        if (player.isInsideVehicle())                                          return true; // boats, minecarts, horses, etc.
        if (player.isGliding())                                                return true; // elytra
        if (player.isInWater() || player.isSwimming())                         return true; // any aquatic movement
        if (vm.hasJoinGrace(player.getUniqueId()))                             return true;
        if (isOnSlipperyOrBouncy(player.getLocation()))                        return true; // ice / slime
        if (isOnSoulBlock(player.getLocation()))                               return true; // soul sand / soil
        return false;
    }

    private boolean isInCobweb(Player player) {
        var block = player.getLocation().getBlock().getType();
        var blockAbove = player.getLocation().clone().add(0, 1, 0).getBlock().getType();
        return block == Material.COBWEB || blockAbove == Material.COBWEB;
    }

    /**
     * Returns true when the player is standing on or near a block that
     * can produce legitimate super-speed:
     *   Ice / Packed Ice / Blue Ice / Frosted Ice — frictionless, speed builds
     *   Slime blocks — horizontal bouncing momentum
     */
    private boolean isOnSlipperyOrBouncy(Location loc) {
        Block b1 = loc.clone().subtract(0, 0.1, 0).getBlock();
        Block b2 = loc.clone().subtract(0, 0.6, 0).getBlock();
        return isIceOrSlime(b1) || isIceOrSlime(b2);
    }

    private boolean isIceOrSlime(Block b) {
        return switch (b.getType()) {
            case ICE, PACKED_ICE, BLUE_ICE, FROSTED_ICE, SLIME_BLOCK -> true;
            default -> false;
        };
    }

    /**
     * Soul Sand / Soul Soil + Soul Speed exemption.
     *
     * The original comment claimed Soul Speed III sprint ≈ 0.25 b/t and
     * would stay under BASE (0.300).  That is wrong.  Actual values:
     *   Soul Speed I  sprint ≈ 0.21 b/t  — fine
     *   Soul Speed II sprint ≈ 0.32 b/t  — exceeds BASE → false ban
     *   Soul Speed III sprint ≈ 0.42 b/t — well above BASE
     *
     * Calculating the exact per-level cap (soul sand slow × sprint
     * multiplier × soul speed level × potion stack) is brittle.
     * Full exemption on soul sand/soil is the correct approach — the
     * same treatment as ice — since the movement is physically bounded
     * by the block's friction and cannot be exploited for free speed.
     */
    private boolean isOnSoulBlock(Location loc) {
        Block b1 = loc.clone().subtract(0, 0.1, 0).getBlock();
        Block b2 = loc.clone().subtract(0, 0.6, 0).getBlock();
        return isSoulBlock(b1) || isSoulBlock(b2);
    }

    private boolean isSoulBlock(Block b) {
        return b.getType() == Material.SOUL_SAND || b.getType() == Material.SOUL_SOIL;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // VL / flag / cleanup
    // ─────────────────────────────────────────────────────────────────────────

    private void flag(Player player, UUID id, String reason) {
        vm.incrementSpeedVL(id, 1);
        int vl        = vm.getSpeedVL(id);
        int threshold = plugin.getConfig().getInt("settings.speed-vl-threshold", 6);
        debugLog(player, reason + " VL=" + vl + "/" + threshold);
        if (vl >= threshold) {
            vm.remove(id);
            removePlayer(id);
            bm.banPlayer(player, reason.split(" ")[0]); // "Speed[Fast]"
        }
    }

    /** Called by PlayerStateListener on quit, kick, teleport, and vehicle exit. */
    public void removePlayer(UUID id) {
        prevX.remove(id);
        prevZ.remove(id);
        fastTicks.remove(id);
        lastMoveMs.remove(id);
    }

    private void debugLog(Player player, String msg) {
        if (plugin.getConfig().getBoolean("debug.enabled", false)) {
            plugin.getLogger().info("[DEBUG][Speed] " + player.getName() + " » " + msg);
        }
    }
}

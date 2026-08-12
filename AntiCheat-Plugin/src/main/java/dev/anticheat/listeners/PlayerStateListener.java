package dev.anticheat.listeners;

import dev.anticheat.AntiCheatPlugin;
import dev.anticheat.managers.ViolationManager;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

public class PlayerStateListener implements Listener {

    private final AntiCheatPlugin plugin;
    private final ViolationManager vm;

    public PlayerStateListener(AntiCheatPlugin plugin) {
        this.plugin = plugin;
        this.vm = plugin.getViolationManager();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();

        // Enforce UUID ban — covers players who changed their username
        String uuidKick = plugin.getBanManager().getUUIDBanKickMessage(id);
        if (uuidKick != null) {
            player.kickPlayer(uuidKick);
            return;
        }

        vm.giveJoinGrace(id);
        vm.setPrevY(id, player.getLocation().getY());
        vm.setWasOnGround(id, true);
        vm.setLastSafeLocation(id, player.getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        cleanupPlayer(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKick(PlayerKickEvent event) {
        // Also clean up on kick (e.g. when banPlayer kicks the player)
        cleanupPlayer(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        vm.resetFlyVL(id);
        vm.resetAirTicks(id);
        vm.giveTeleportGrace(id);
        vm.setWasOnGround(id, true);
        cleanupListenerState(id);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTeleport(PlayerTeleportEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        vm.giveTeleportGrace(id);
        vm.resetAirTicks(id);
        vm.setWasOnGround(id, true);
        if (event.getTo() != null) {
            vm.setPrevY(id, event.getTo().getY());
            double teleportY = event.getTo().getY();
            if (teleportY > 100) {
                int extraTicks = (int) ((teleportY - 100) / 5.0) + 40;
                if (extraTicks > 120) extraTicks = 120;
                vm.giveTeleportGraceTicks(id, extraTicks);
            }
        }
        cleanupListenerState(id);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        vm.giveDamageGrace(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onVelocity(PlayerVelocityEvent event) {
        // Two-tier grace based on how long the velocity keeps the player
        // above the normal fly-check thresholds.
        //
        // LARGE launch (wind charge, explosion, cannon, plugin launches):
        //   Y > 0.6 or total length > 1.0.
        //
        //   Wind charges thrown at an angle have a moderate Y component
        //   (0.5–0.8 b/t) but high XZ, putting their total vector length in
        //   the 1.0–2.0 range.  The old thresholds (Y > 0.8 || length > 1.5)
        //   missed angled wind charges, sending them into the weaker
        //   damageGrace (10 ticks) branch — not long enough for the velocity
        //   to bleed off before checks resumed.  Lowering both thresholds
        //   catches all wind-charge vectors while still leaving regular
        //   arrow/mob knockback (typical length 0.4–0.9) in the medium tier.
        //
        //   teleportGrace (20 ticks) keeps checks quiet until the velocity
        //   has bled off to safe levels.
        //
        // REGULAR knockback (arrows, mob hits, minor explosions):
        //   Smaller vectors — damageGrace (10 ticks) is sufficient.
        var vel = event.getVelocity();
        UUID id  = event.getPlayer().getUniqueId();
        if (vel.getY() > 0.6 || vel.length() > 1.0) {
            // Large vertical launch: wind charge, mace smash bounce, explosion,
            // cannon, or any plugin-applied burst.
            //
            // Three things are required here, not just grace:
            //
            //  1. teleportGrace (20 ticks) — suppresses fly/speed checks while
            //     the velocity bleeds off.
            //
            //  2. resetAirTicks — the mace smash hits after a long fall, so
            //     airTicks can be 40+ before the bounce even fires.  Without a
            //     reset, UpPostApex (threshold 25) trips on the very first tick
            //     after grace ends.  Resetting to 0 means airTicks = 20 when
            //     grace expires, giving 5 clean ticks before UpPostApex could
            //     ever fire — by which point the player is already descending.
            //
            //  3. cleanupListenerState — wipes prevDeltaY, gravityStreak,
            //     upTicks, and speed tracking so the checks start fresh from
            //     the bounce, not from stale mid-fall values.
            vm.giveTeleportGrace(id);
            vm.resetAirTicks(id);
            cleanupListenerState(id);
        } else if (vel.getY() > 0.3
                || Math.abs(vel.getX()) > 0.5
                || Math.abs(vel.getZ()) > 0.5
                || vel.length() > 0.7) {
            // Regular knockback: arrows, mob hits, minor explosions.
            vm.giveDamageGrace(id);
        }
    }

    /**
     * Wind charge grace — projectile-hit approach.
     *
     * PlayerVelocityEvent is NOT reliably fired for wind charge explosions in
     * 1.21 because the velocity burst is applied at the NMS physics level,
     * bypassing Player.setVelocity().  The velocity handler below is a
     * fallback only; this is the primary detection path.
     *
     * When a wind charge (player-thrown or breeze-launched) hits something we
     * immediately give teleport-grace + reset state to every player within the
     * blast radius (6 blocks).  Grace fires BEFORE the velocity lands on the
     * player, so fly/speed checks are already suppressed when the burst hits.
     *
     * Radius 6 blocks: the wind charge burst affects ~4-5 blocks; the extra
     * buffer covers slightly-off-centre placements and lag.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onWindChargeHit(ProjectileHitEvent event) {
        EntityType type = event.getEntity().getType();
        if (type != EntityType.WIND_CHARGE && type != EntityType.BREEZE_WIND_CHARGE) return;

        Location loc = event.getEntity().getLocation();
        World world = loc.getWorld();
        if (world == null) return;

        for (Entity nearby : world.getNearbyEntities(loc, 6, 6, 6)) {
            if (!(nearby instanceof Player player)) continue;
            UUID id = player.getUniqueId();
            vm.giveTeleportGrace(id);
            vm.resetAirTicks(id);
            cleanupListenerState(id);
            // Wind charge grants fall-damage immunity on landing — skip NoFall check
            plugin.getNoFallListener().markSkipNextLanding(id);
        }
    }

    /**
     * Mace + Wind Burst grace — attacker-side.
     *
     * The Wind Burst enchantment launches the ATTACKER upward on a successful
     * smash hit.  Like wind charge explosions, the velocity is applied at the
     * NMS physics level and does NOT fire PlayerVelocityEvent, so the velocity
     * handler below never catches it.
     *
     * We listen to EntityDamageByEntityEvent: when the damager is a player
     * holding a mace with Wind Burst, give them the full large-launch treatment
     * (teleportGrace + airTicks reset + state wipe) before their next move
     * event arrives.  Wind Burst only activates on a smash (attacker airborne),
     * but checking !isOnGround() would add complexity for zero benefit — giving
     * grace on a ground-level mace hit is harmless.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMaceWindBurst(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;

        ItemStack held = attacker.getInventory().getItemInMainHand();
        if (held.getType() != Material.MACE) return;
        if (!held.containsEnchantment(Enchantment.WIND_BURST)) return;

        UUID id = attacker.getUniqueId();

        // Calculate how many ticks the player will legitimately be ascending.
        //
        // Wind Burst launches the attacker at approximately 0.9 * level b/t.
        // Using vanilla drag (0.98) and gravity (0.08), the apex tick is:
        //   n = ln(GRAVITY / (v0 * (1 - DRAG) + GRAVITY)) / ln(DRAG)
        //     = ln(0.08 / (v0 * 0.02 + 0.08)) / ln(0.98)
        //
        // Level 1 → v0≈0.9  → apex ~10 t → grace 18
        // Level 2 → v0≈1.8  → apex ~18 t → grace 26
        // Level 3 → v0≈2.7  → apex ~25 t → grace 33
        // Level 10 → v0≈9.0 → apex ~54 t → grace 62
        //
        // We add 8 ticks of buffer above the apex so the player is clearly
        // descending before checks resume.
        int level   = held.getEnchantmentLevel(Enchantment.WIND_BURST);
        double v0   = 0.9 * level;
        int apexTick = (int) Math.ceil(
                Math.log(0.08 / (v0 * 0.02 + 0.08)) / Math.log(0.98));
        int graceTicks = apexTick + 8;

        vm.giveTeleportGraceTicks(id, graceTicks);
        vm.resetAirTicks(id);
        cleanupListenerState(id);
        // Wind Burst also grants fall-damage immunity on the launch landing
        plugin.getNoFallListener().markSkipNextLanding(id);
    }

    /**
     * Riptide-trident grace.
     *
     * A riptide throw launches the player at extreme velocity — both horizontal
     * and vertical — that would immediately trip the fly AND speed checks.
     * We give teleport-grace (20 ticks) so checks stay silent while the burst
     * velocity bleeds off under gravity/drag.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onRiptide(PlayerRiptideEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        vm.giveTeleportGrace(id);
        cleanupListenerState(id); // wipe stale motion state before riptide lands
    }

    /**
     * Vehicle enter grace — mounting a horse, boat, minecart, etc.
     *
     * When a player mounts a vehicle their Y jumps immediately to the vehicle's
     * passenger position (e.g. horse-back is ~1.5 blocks above ground).  That
     * single-tick Y spike exceeds the UpVelocity threshold and trips the fly
     * check before isInsideVehicle() is fully settled.  Giving teleport-grace
     * + resetting listener state at mount time prevents any false fly/nofall
     * flags during the mount animation.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onVehicleEnter(VehicleEnterEvent event) {
        if (!(event.getEntered() instanceof Player player)) return;
        UUID id = player.getUniqueId();
        vm.giveTeleportGrace(id);
        vm.resetAirTicks(id);
        vm.setPrevY(id, player.getLocation().getY());
        vm.setWasOnGround(id, true);
        cleanupListenerState(id);
    }

    /**
     * Vehicle exit grace.
     *
     * While inside a vehicle (boat, minecart, horse, etc.) the player is
     * exempt from all fly checks — their Y is driven by the vehicle, not
     * vanilla jump physics.  On dismount the vehicle's velocity is transferred
     * to the player, so the first few move events after exiting look like
     * abnormal airborne motion.  We wipe all stale per-listener motion state
     * and grant teleport-grace (20 ticks) so checks don't fire until the
     * player's velocity has normalised under gravity.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onVehicleExit(VehicleExitEvent event) {
        if (!(event.getExited() instanceof Player player)) return;
        UUID id = player.getUniqueId();
        vm.giveTeleportGrace(id);
        vm.resetAirTicks(id);
        vm.setPrevY(id, player.getLocation().getY());
        vm.setWasOnGround(id, false); // player may be mid-air after dismount
        cleanupListenerState(id);     // wipes prevDeltaY, upTicks, hoverTicks, etc.
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Safe-location tracker — updated whenever the player is solidly grounded.
    // Used by the rubberband punishment to teleport players back.
    // ─────────────────────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMoveUpdateSafe(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        // Only save when grounded and not in any grace period
        if (!player.isOnGround()) return;
        if (player.isFlying() || player.isInsideVehicle() || player.isGliding()) return;
        UUID id = player.getUniqueId();
        if (vm.hasJoinGrace(id) || vm.hasTeleportGrace(id)) return;
        vm.setLastSafeLocation(id, event.getTo());
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Full cleanup: ViolationManager data + all per-listener HashMaps.
     * Called on quit/kick to prevent memory leaks.
     */
    private void cleanupPlayer(UUID id) {
        vm.remove(id);
        cleanupListenerState(id);
    }

    /**
     * Cleans only per-listener motion state (not VL/grace data).
     * Safe to call on teleport/respawn without losing VL counters.
     */
    private void cleanupListenerState(UUID id) {
        plugin.getFlyListener().removePlayer(id);
        plugin.getReachListener().removePlayer(id);
        plugin.getSpeedListener().removePlayer(id);
        plugin.getAirPlaceListener().removePlayer(id);
        plugin.getInventoryAttackListener().removePlayer(id);
        plugin.getMiscCheatListener().removePlayer(id);
        plugin.getAntiKnockbackListener().removePlayer(id);
        plugin.getNoFallListener().removePlayer(id);
        plugin.getInventoryWalkListener().removePlayer(id);
        plugin.getFastLadderListener().removePlayer(id);
        plugin.getSnowWalkListener().removePlayer(id);
        plugin.getScaffoldListener().removePlayer(id);
        plugin.getClickTpListener().removePlayer(id);
        plugin.getVClipListener().removePlayer(id);
        plugin.getCritListener().removePlayer(id);
        plugin.getImpossibleSprintListener().removePlayer(id);

        plugin.getNoWebListener().removePlayer(id);
        plugin.getBoatFlyListener().removePlayer(id);
        plugin.getJetpackListener().removePlayer(id);
        plugin.getCombatSimulationListener().removePlayer(id);
        plugin.getMaceDamageListener().removePlayer(id);
        plugin.getElytraFlightListener().removePlayer(id);
        plugin.getTriggerBotListener().removePlayer(id);
        plugin.getMoveSimListener().removePlayer(id);
        plugin.getAntiTimerListener().removePlayer(id);

        plugin.getAntiFastBreakListener().removePlayer(id);

    }
}

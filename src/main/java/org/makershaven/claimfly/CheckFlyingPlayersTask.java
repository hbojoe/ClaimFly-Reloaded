package org.makershaven.claimfly;

import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class CheckFlyingPlayersTask extends BukkitRunnable {

    private static final int MILLIS_PER_SECOND = 1000;
    private static final int SLOW_FALLING_REFRESH_TICKS = 200;
    private static final int SLOW_FALLING_AMPLIFIER = 0;

    private PlayerTracker playerTracker;
    private FlightCheck flightCheck;
    private Map<UUID, Long> claimExitGraceDeadlines;
    private Set<UUID> managedSlowFallingPlayers;
    private long claimExitGraceMillis;
    private boolean slowFallingOnClaimExit;
    private String claimExitGraceMessage;

    CheckFlyingPlayersTask(ClaimFly plugin) {

        this.playerTracker = plugin.playerTracker;
        this.flightCheck = new FlightCheck(plugin);
        this.claimExitGraceDeadlines = new HashMap<>();
        this.managedSlowFallingPlayers = new HashSet<>();
        this.claimExitGraceMillis = Math.max(0, plugin.getConfig().getInt("claim-exit-flight-grace-seconds", 3))
                * MILLIS_PER_SECOND;
        this.slowFallingOnClaimExit = plugin.getConfig().getBoolean("slow-falling-on-claim-exit", true);
        this.claimExitGraceMessage = plugin.getConfig().getString("message.claim-exit-flight-grace",
                "&eFlight will disable in &63&e seconds.");
    }

    @Override
    public void run() {

            checkFlyingPlayers();

    }
    private void checkFlyingPlayers() {
        String checkResult;
        long now = System.currentTimeMillis();
        Set<UUID> onlineTrackedPlayerIds = new HashSet<>();

        for (Player player : playerTracker.getTrackedPlayersSet()) {
            onlineTrackedPlayerIds.add(player.getUniqueId());
            updateManagedSlowFalling(player);

            if (FlightCheck.hasNaturalFlight(player)) {
                claimExitGraceDeadlines.remove(player.getUniqueId());
                removeManagedSlowFalling(player);
                continue;
            }

            if (player.getAllowFlight() || player.isFlying()) {
                checkResult = flightCheck.check(player);
                if (checkResult.equals(flightCheck.getFLIGHT_ALLOWED())) {
                    claimExitGraceDeadlines.remove(player.getUniqueId());
                    removeManagedSlowFalling(player);
                    continue;
                }

                if (shouldDelayFlightDisable(player, now)) {
                    continue;
                }

                FlightCheck.disableManagedFlight(player);
                applyManagedSlowFalling(player);
                player.sendMessage(ChatColor.translateAlternateColorCodes('&', checkResult));
            }
        }

        claimExitGraceDeadlines.keySet().removeIf(uuid -> !onlineTrackedPlayerIds.contains(uuid));
        managedSlowFallingPlayers.removeIf(uuid -> !onlineTrackedPlayerIds.contains(uuid));
    }

    private boolean shouldDelayFlightDisable(Player player, long now) {
        if (claimExitGraceMillis <= 0) {
            return false;
        }

        UUID playerId = player.getUniqueId();
        Long deadline = claimExitGraceDeadlines.get(playerId);

        if (deadline == null) {
            claimExitGraceDeadlines.put(playerId, now + claimExitGraceMillis);
            sendClaimExitGraceMessage(player);
            return true;
        }

        if (now < deadline) {
            return true;
        }

        claimExitGraceDeadlines.remove(playerId);
        return false;
    }

    private void sendClaimExitGraceMessage(Player player) {
        int graceSeconds = Math.max(1, (int) Math.ceil(claimExitGraceMillis / (double) MILLIS_PER_SECOND));
        String message = claimExitGraceMessage.replace("%seconds%", Integer.toString(graceSeconds));

        player.sendMessage(ChatColor.translateAlternateColorCodes('&', message));
    }

    private void applyManagedSlowFalling(Player player) {
        if (!slowFallingOnClaimExit || isGrounded(player) || canUseElytra(player)
                || player.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
            return;
        }

        player.addPotionEffect(createSlowFallingEffect(), true);
        managedSlowFallingPlayers.add(player.getUniqueId());
    }

    private void updateManagedSlowFalling(Player player) {
        if (!managedSlowFallingPlayers.contains(player.getUniqueId())) {
            return;
        }

        if (isGrounded(player) || canUseElytra(player) || FlightCheck.hasNaturalFlight(player)) {
            removeManagedSlowFalling(player);
            return;
        }

        player.addPotionEffect(createSlowFallingEffect(), true);
    }

    private void removeManagedSlowFalling(Player player) {
        if (!managedSlowFallingPlayers.remove(player.getUniqueId())) {
            return;
        }

        PotionEffect currentEffect = player.getPotionEffect(PotionEffectType.SLOW_FALLING);
        if (currentEffect != null && currentEffect.getAmplifier() == SLOW_FALLING_AMPLIFIER) {
            player.removePotionEffect(PotionEffectType.SLOW_FALLING);
        }
    }

    private PotionEffect createSlowFallingEffect() {
        return new PotionEffect(PotionEffectType.SLOW_FALLING, SLOW_FALLING_REFRESH_TICKS,
                SLOW_FALLING_AMPLIFIER, false, false, true);
    }

    void clearClaimExitState(Player player) {
        claimExitGraceDeadlines.remove(player.getUniqueId());
        removeManagedSlowFalling(player);
    }

    void clearManagedSlowFallingIfUnneeded(Player player) {
        if (managedSlowFallingPlayers.contains(player.getUniqueId()) && (isGrounded(player) || canUseElytra(player))) {
            removeManagedSlowFalling(player);
        }
    }

    private boolean canUseElytra(Player player) {
        ItemStack chestplate = player.getInventory().getChestplate();
        return player.isGliding() || (chestplate != null && chestplate.getType() == Material.ELYTRA);
    }

    private boolean isGrounded(Player player) {
        if (player.isOnGround()) {
            return true;
        }

        Location location = player.getLocation();
        if (location.getWorld() == null) {
            return false;
        }

        if (location.getY() <= location.getWorld().getMinHeight()) {
            return true;
        }

        return !location.clone().subtract(0, 0.1, 0).getBlock().getCollisionShape().getBoundingBoxes().isEmpty();
    }

}

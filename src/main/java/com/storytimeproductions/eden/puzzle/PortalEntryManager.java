package com.storytimeproductions.eden.puzzle;

import com.storytimeproductions.eden.Eden;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Handles the final step of the lobby narrative: a player stepping into the configured nether
 * portal.
 *
 * <p>On first entry the portal is cancelled, the cinematic (pumpkin + no-HUD pack) is removed, the
 * player's inventory is cleared, and they are teleported to the configured survival-world
 * destination. STweaks then gives the StoryTime Guide and Threshold Key.
 */
public class PortalEntryManager implements Listener {

  private final Eden plugin;

  // Portal trigger region (lobby world)
  private String lobbyWorld;
  private boolean hasTriggerRegion;
  private double minX, maxX, minY, maxY, minZ, maxZ;

  // Players currently inside the trigger region — prevents repeated firing on every move tick
  private final Set<UUID> insideRegion = new HashSet<>();

  // Survival destination
  private String destWorldName;
  private double destX, destY, destZ;
  private float destYaw, destPitch;

  public PortalEntryManager(Eden plugin) {
    this.plugin = plugin;
    reload();
  }

  public void reload() {
    ConfigurationSection trigger = plugin.getConfig().getConfigurationSection("portal-trigger");
    lobbyWorld = "lobby";
    hasTriggerRegion = false;
    if (trigger != null) {
      lobbyWorld = trigger.getString("world", "lobby");
      if (trigger.contains("min-x") && trigger.contains("max-x")) {
        hasTriggerRegion = true;
        minX = Math.min(trigger.getDouble("min-x"), trigger.getDouble("max-x"));
        maxX = Math.max(trigger.getDouble("min-x"), trigger.getDouble("max-x"));
        minY = Math.min(trigger.getDouble("min-y"), trigger.getDouble("max-y"));
        maxY = Math.max(trigger.getDouble("min-y"), trigger.getDouble("max-y"));
        minZ = Math.min(trigger.getDouble("min-z"), trigger.getDouble("max-z"));
        maxZ = Math.max(trigger.getDouble("min-z"), trigger.getDouble("max-z"));
        // Expand zero-width axes by 0.5 so integer block coords work with floating-point positions
        if (minX == maxX) {
          minX -= 0.5;
          maxX += 0.5;
        }
        if (minY == maxY) {
          minY -= 0.5;
          maxY += 0.5;
        }
        if (minZ == maxZ) {
          minZ -= 0.5;
          maxZ += 0.5;
        }
      }
    }

    ConfigurationSection dest = plugin.getConfig().getConfigurationSection("survival-destination");
    destWorldName = "world";
    destX = 0.5;
    destY = 64.0;
    destZ = 0.5;
    destYaw = 0f;
    destPitch = 0f;
    if (dest != null) {
      destWorldName = dest.getString("world", "world");
      destX = dest.getDouble("x", 0.5);
      destY = dest.getDouble("y", 64.0);
      destZ = dest.getDouble("z", 0.5);
      destYaw = (float) dest.getDouble("yaw", 0.0);
      destPitch = (float) dest.getDouble("pitch", 0.0);
    }
  }

  @EventHandler
  public void onPlayerMove(PlayerMoveEvent event) {
    // Skip if only head rotation changed
    if (!event.hasChangedBlock()) return;

    Player player = event.getPlayer();
    Location to = event.getTo();
    if (to == null || to.getWorld() == null) return;
    if (!to.getWorld().getName().equals(lobbyWorld)) {
      insideRegion.remove(player.getUniqueId());
      return;
    }

    boolean inRegion = isInTriggerRegion(to);

    if (inRegion && insideRegion.add(player.getUniqueId())) {
      // Player just entered the region this tick — fire the trigger
      handlePortalTrigger(player);
    } else if (!inRegion) {
      insideRegion.remove(player.getUniqueId());
    }
  }

  @EventHandler
  public void onPlayerQuit(PlayerQuitEvent event) {
    insideRegion.remove(event.getPlayer().getUniqueId());
  }

  private boolean isInTriggerRegion(Location loc) {
    if (!hasTriggerRegion) return false;
    double px = loc.getX(), py = loc.getY(), pz = loc.getZ();
    return px >= minX && px <= maxX && py >= minY && py <= maxY && pz >= minZ && pz <= maxZ;
  }

  private void handlePortalTrigger(Player player) {
    if (plugin.getPuzzleManager().isPortalUnlocked(player)) {
      plugin
          .getServer()
          .getScheduler()
          .runTaskLater(plugin, () -> player.performCommand("spawn"), 2L);
      return;
    }

    if (!plugin.getPuzzleManager().isPanelSolved(player)) {
      return;
    }

    // First-time completion — STweaks SurvivalRewardManager gives items on world change
    plugin.getPuzzleManager().unlockPortal(player);
    plugin.getCinematicManager().removeCinematic(player);
    plugin.getCinematicManager().removeStEdenPack(player);
    player.getInventory().clear();

    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              if (!player.isOnline()) return;
              teleportToSurvival(player);
            },
            2L);
  }

  public void teleportToSurvival(Player player) {
    // Use Multiverse world-switch first (same pattern as StLobbyCommand), then precision teleport
    plugin
        .getServer()
        .dispatchCommand(
            plugin.getServer().getConsoleSender(),
            "mv tp " + player.getName() + " " + destWorldName);
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              if (!player.isOnline()) return;
              World world = plugin.getServer().getWorld(destWorldName);
              if (world == null) {
                plugin
                    .getLogger()
                    .warning("Survival destination world '" + destWorldName + "' not found.");
                return;
              }
              player.teleport(new Location(world, destX, destY, destZ, destYaw, destPitch));
            },
            5L);
  }
}

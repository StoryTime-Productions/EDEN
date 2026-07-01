package com.storytimeproductions.eden.puzzle;

import com.storytimeproductions.eden.Eden;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Manages a single rotating, bobbing ItemDisplay in the corridor. The display is only shown to
 * players who have solved the activation panel (unlocked the corridor door). Its location and item
 * are persisted in config so they survive restarts.
 */
public class CorridorDisplayManager implements Listener {

  private final Eden plugin;

  private ItemDisplay entity = null;
  private BukkitTask animationTask = null;

  public CorridorDisplayManager(Eden plugin) {
    this.plugin = plugin;
    reload();
  }

  public void reload() {
    cancelAndRemove();

    ConfigurationSection cfg = plugin.getConfig().getConfigurationSection("corridor-display");
    if (cfg == null) return;

    String worldName = cfg.getString("world");
    if (worldName == null) return;
    World world = plugin.getServer().getWorld(worldName);
    if (world == null) return;

    Location loc = new Location(world, cfg.getDouble("x"), cfg.getDouble("y"), cfg.getDouble("z"));
    ItemStack item = cfg.getItemStack("item");
    if (item == null) return;

    spawn(loc, item);
    hideFromIneligiblePlayers();
  }

  /**
   * Saves the display location and item to config, then respawns the entity. Called from the debug
   * command.
   */
  public void setDisplay(Location loc, ItemStack item) {
    cancelAndRemove();

    plugin.getConfig().set("corridor-display.world", loc.getWorld().getName());
    plugin.getConfig().set("corridor-display.x", loc.getX());
    plugin.getConfig().set("corridor-display.y", loc.getY());
    plugin.getConfig().set("corridor-display.z", loc.getZ());
    plugin.getConfig().set("corridor-display.item", item.asOne());
    plugin.saveConfig();

    spawn(loc, item.asOne());
    hideFromIneligiblePlayers();
  }

  /** Reveals the display for a player (reverses a prior hideEntity). Call when panel is solved. */
  public void showFor(Player player) {
    if (entity != null && entity.isValid()) {
      player.showEntity(plugin, entity);
    }
  }

  /** Hides the display from a player. Call on reset. */
  public void hideFor(Player player) {
    if (entity != null && entity.isValid()) {
      player.hideEntity(plugin, entity);
    }
  }

  @EventHandler
  public void onPlayerJoin(PlayerJoinEvent event) {
    Player player = event.getPlayer();
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              if (!player.isOnline() || entity == null || !entity.isValid()) return;
              // Hide from players who haven't solved the panel yet; visible by default otherwise.
              if (!plugin.getPuzzleManager().isPanelSolved(player)) {
                player.hideEntity(plugin, entity);
              }
            },
            40L);
  }

  private void spawn(Location loc, ItemStack item) {
    // Force the chunk to stay loaded so the entity is never cleaned up server-side.
    loc.getChunk().addPluginChunkTicket(plugin);

    entity =
        loc.getWorld()
            .spawn(
                loc,
                ItemDisplay.class,
                d -> {
                  d.setItemStack(item);
                  d.setBillboard(Display.Billboard.FIXED);
                  d.setTransformation(
                      new Transformation(
                          new Vector3f(0f, 0f, 0f),
                          new Quaternionf(),
                          new Vector3f(1f, 1f, 1f),
                          new Quaternionf()));
                  d.setPersistent(false);
                  // Visible by default; unsolved players are hidden via hideEntity on join.
                });

    final long[] tick = {0L};
    animationTask =
        plugin
            .getServer()
            .getScheduler()
            .runTaskTimer(
                plugin,
                () -> {
                  if (!entity.isValid()) {
                    animationTask.cancel();
                    return;
                  }
                  long t = tick[0]++;
                  float yAngle = (float) (t * 2 * Math.PI / 80.0);
                  float bobY = (float) (Math.sin(t * 2 * Math.PI / 60.0) * 0.12);
                  entity.setTransformation(
                      new Transformation(
                          new Vector3f(0f, bobY, 0f),
                          new Quaternionf().rotateY(yAngle),
                          new Vector3f(1f, 1f, 1f),
                          new Quaternionf()));
                },
                0L,
                1L);
  }

  private void hideFromIneligiblePlayers() {
    if (entity == null || !entity.isValid()) return;
    for (Player player : plugin.getServer().getOnlinePlayers()) {
      if (!plugin.getPuzzleManager().isPanelSolved(player)) {
        player.hideEntity(plugin, entity);
      }
    }
  }

  private void cancelAndRemove() {
    if (animationTask != null) {
      animationTask.cancel();
      animationTask = null;
    }
    if (entity != null) {
      entity.getLocation().getChunk().removePluginChunkTicket(plugin);
      entity.remove();
      entity = null;
    }
  }
}

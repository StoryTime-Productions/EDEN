package com.storytimeproductions.eden.listeners;

import com.storytimeproductions.eden.Eden;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

/**
 * Plays zone ambient sounds in a seamless loop. Zone boundaries are axis-aligned boxes defined in
 * config.yml under {@code zones.*}. Each zone's {@code ambient-duration-ticks} must match the
 * actual OGG file length so the loop task fires at the right moment.
 */
public class ZoneAmbientListener implements Listener {

  private final Eden plugin;
  private final Map<UUID, String> currentZone = new HashMap<>();
  private final Map<UUID, String> activeSound = new HashMap<>();
  private final Map<UUID, BukkitTask> loopTasks = new HashMap<>();

  public ZoneAmbientListener(Eden plugin) {
    this.plugin = plugin;
    startZoneCheckTask();
  }

  private void startZoneCheckTask() {
    new BukkitRunnable() {
      @Override
      public void run() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
          UUID id = player.getUniqueId();
          String zone = detectZone(player.getLocation());
          String previousZone = currentZone.get(id);

          if (Objects.equals(zone, previousZone)) continue;

          currentZone.put(id, zone);
          stopLoop(player);

          if (zone != null) startLoop(player, zone);
        }
      }
    }.runTaskTimer(plugin, 20L, 20L);
  }

  private void startLoop(Player player, String zone) {
    ConfigurationSection cfg = plugin.getConfig().getConfigurationSection("zones." + zone);
    if (cfg == null) return;

    String soundKey = cfg.getString("ambient-sound");
    if (soundKey == null) return;

    float volume = (float) cfg.getDouble("ambient-volume", 0.4);
    float pitch = (float) cfg.getDouble("ambient-pitch", 1.0);
    long durationTicks = cfg.getLong("ambient-duration-ticks", 200);

    UUID id = player.getUniqueId();
    activeSound.put(id, soundKey);
    plugin.getSoundEngine().playFor(player, soundKey, volume, pitch);

    BukkitTask task =
        new BukkitRunnable() {
          @Override
          public void run() {
            Player p = plugin.getServer().getPlayer(id);
            if (p == null || !p.isOnline() || !zone.equals(currentZone.get(id))) {
              cancel();
              return;
            }
            plugin.getSoundEngine().stop(p, soundKey);
            plugin.getSoundEngine().playFor(p, soundKey, volume, pitch);
          }
        }.runTaskTimer(plugin, durationTicks, durationTicks);

    loopTasks.put(id, task);
  }

  private void stopLoop(Player player) {
    UUID id = player.getUniqueId();
    BukkitTask task = loopTasks.remove(id);
    if (task != null) task.cancel();
    String sound = activeSound.remove(id);
    if (sound != null) plugin.getSoundEngine().stop(player, sound);
  }

  public String detectZonePublic(Location loc) {
    return detectZone(loc);
  }

  /** Returns the most specific zone the location belongs to, or null if none. */
  private String detectZone(Location loc) {
    if (loc.getWorld() == null) return null;
    ConfigurationSection zones = plugin.getConfig().getConfigurationSection("zones");
    if (zones == null) return null;

    String[] priority = {"portal", "corridor", "bunker", "inner", "outer", "border"};
    for (String zoneName : priority) {
      ConfigurationSection zone = zones.getConfigurationSection(zoneName);
      if (zone == null) continue;

      String worldName = zone.getString("world", "lobby");
      if (!loc.getWorld().getName().equals(worldName)) continue;

      double x1 = zone.getDouble("min-x"), x2 = zone.getDouble("max-x");
      double y1 = zone.getDouble("min-y"), y2 = zone.getDouble("max-y");
      double z1 = zone.getDouble("min-z"), z2 = zone.getDouble("max-z");
      if (loc.getX() >= Math.min(x1, x2)
          && loc.getX() <= Math.max(x1, x2)
          && loc.getY() >= Math.min(y1, y2)
          && loc.getY() <= Math.max(y1, y2)
          && loc.getZ() >= Math.min(z1, z2)
          && loc.getZ() <= Math.max(z1, z2)) {
        return zoneName;
      }
    }
    return null;
  }

  @EventHandler
  public void onQuit(PlayerQuitEvent event) {
    stopLoop(event.getPlayer());
    currentZone.remove(event.getPlayer().getUniqueId());
  }
}

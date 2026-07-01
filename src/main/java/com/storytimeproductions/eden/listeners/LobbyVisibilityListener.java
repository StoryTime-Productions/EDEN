package com.storytimeproductions.eden.listeners;

import com.storytimeproductions.eden.Eden;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Hides lobby players from each other until they complete the puzzle (portal unlocked). Once a
 * player unlocks the portal they can see everyone; unsolved players see no one.
 */
public class LobbyVisibilityListener implements Listener {

  private final Eden plugin;

  public LobbyVisibilityListener(Eden plugin) {
    this.plugin = plugin;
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
              if (!player.isOnline()) return;
              if (player.getWorld().getName().equals(lobbyWorld())) {
                player.setGameMode(GameMode.ADVENTURE);
              }
              refresh(player);
            },
            40L);
  }

  @EventHandler
  public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
    Player player = event.getPlayer();
    String lobby = lobbyWorld();

    if (player.getWorld().getName().equals(lobby)) {
      // Entered the lobby — enforce adventure mode and apply hiding rules.
      player.setGameMode(GameMode.ADVENTURE);
      // Re-apply after a short delay to win any race with other world-change handlers.
      plugin
          .getServer()
          .getScheduler()
          .runTaskLater(
              plugin,
              () -> {
                if (player.isOnline() && player.getWorld().getName().equals(lobby)) {
                  player.setGameMode(GameMode.ADVENTURE);
                }
              },
              5L);
      plugin
          .getServer()
          .getScheduler()
          .runTaskLater(
              plugin,
              () -> {
                if (player.isOnline()) refresh(player);
              },
              5L);
    } else if (event.getFrom().getName().equals(lobby)) {
      // Left the lobby — restore survival mode, remove ST-EDEN pack, and full visibility.
      player.setGameMode(GameMode.SURVIVAL);
      plugin.getCinematicManager().removeStEdenPack(player);
      for (Player other : plugin.getServer().getOnlinePlayers()) {
        if (other.equals(player)) continue;
        player.showPlayer(plugin, other);
        other.showPlayer(plugin, player);
      }
    }
  }

  /**
   * Recalculates visibility between {@code player} and every other lobby player based on their
   * current puzzle state.
   */
  private void refresh(Player player) {
    String lobby = lobbyWorld();
    boolean inLobby = player.getWorld().getName().equals(lobby);
    boolean solved = plugin.getPuzzleManager().isPortalUnlocked(player);

    for (Player other : plugin.getServer().getOnlinePlayers()) {
      if (other.equals(player)) continue;
      boolean otherInLobby = other.getWorld().getName().equals(lobby);

      if (inLobby && otherInLobby) {
        // Both in lobby — apply per-player solve gating.
        if (solved) {
          player.showPlayer(plugin, other);
        } else {
          player.hidePlayer(plugin, other);
        }
        if (plugin.getPuzzleManager().isPortalUnlocked(other)) {
          other.showPlayer(plugin, player);
        } else {
          other.hidePlayer(plugin, player);
        }
      } else {
        // Different worlds — restore full visibility.
        player.showPlayer(plugin, other);
        other.showPlayer(plugin, player);
      }
    }
  }

  private String lobbyWorld() {
    return plugin
        .getConfig()
        .getString(
            "portal-trigger.world", plugin.getConfig().getString("settings.lobby-world", "lobby"));
  }
}

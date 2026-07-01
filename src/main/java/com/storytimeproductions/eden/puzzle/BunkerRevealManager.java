package com.storytimeproductions.eden.puzzle;

import com.storytimeproductions.eden.Eden;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/**
 * Sends a per-player fake block change that opens the bunker's iron trapdoor and plays an audio cue
 * once the player has collected all three symbol items (Voss, Reyes, Park).
 *
 * <p>The block change is purely client-side ({@link Player#sendBlockChange}) — it does not alter
 * the actual world state. On relog, players who already have all three clues receive the open state
 * again automatically.
 *
 * <p>Because Minecraft collision is server-authoritative, the trapdoor should be cosmetic: the
 * physical bunker entry (ladder, pit, staircase) should always be traversable. The open trapdoor is
 * a narrative cue that signals the way is clear.
 */
public class BunkerRevealManager implements Listener {

  private final Eden plugin;
  private Location trapdoorLocation;
  private String openSound;

  public BunkerRevealManager(Eden plugin) {
    this.plugin = plugin;
    reload();
  }

  public void reload() {
    trapdoorLocation = null;

    ConfigurationSection cfg = plugin.getConfig().getConfigurationSection("bunker-entrance");
    if (cfg == null) return;

    String worldName =
        cfg.getString("world", plugin.getConfig().getString("settings.lobby-world", "lobby"));
    World world = plugin.getServer().getWorld(worldName);
    if (world == null) return;

    trapdoorLocation =
        new Location(world, cfg.getDouble("x", 0), cfg.getDouble("y", 64), cfg.getDouble("z", 0));
    openSound = cfg.getString("sound", "storytime:puzzle.door_open");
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
              if (player.isOnline()) syncStateFor(player);
            },
            40L);
  }

  @EventHandler
  public void onPlayerRespawn(PlayerRespawnEvent event) {
    Player player = event.getPlayer();
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              if (player.isOnline()) syncStateFor(player);
            },
            40L);
  }

  @EventHandler
  public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
    Player player = event.getPlayer();
    String lobbyWorld =
        plugin
            .getConfig()
            .getString(
                "settings.lobby-world",
                plugin.getConfig().getString("portal-trigger.world", "lobby"));
    if (!player.getWorld().getName().equals(lobbyWorld)) {
      return;
    }
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              if (player.isOnline()) syncStateFor(player);
            },
            20L);
  }

  /**
   * Sends the correct trapdoor state to {@code player} and plays the reveal sound if opening.
   * Called when the player has just collected a clue item — the sound plays only when transitioning
   * to the open state for the first time this interaction.
   */
  public void checkAndReveal(Player player) {
    PuzzleManager pm = plugin.getPuzzleManager();
    if (pm.hasClue(player, "voss") && pm.hasClue(player, "reyes") && pm.hasClue(player, "park")) {
      revealFor(player);
    } else {
      closeFor(player);
    }
  }

  /**
   * Silently syncs the correct trapdoor state for {@code player} without playing any sound. Used on
   * relog and after block-interaction resyncs so the fake state is never overridden by the server's
   * real-block update.
   */
  public void syncStateFor(Player player) {
    PuzzleManager pm = plugin.getPuzzleManager();
    if (pm.hasClue(player, "voss") && pm.hasClue(player, "reyes") && pm.hasClue(player, "park")) {
      sendOpenState(player);
    } else {
      closeFor(player);
    }
  }

  /** Sends the open-trapdoor fake block and plays the sound once for {@code player}. */
  public void revealFor(Player player) {
    sendOpenState(player);
    if (openSound != null && !openSound.isEmpty()) {
      plugin.getSoundEngine().playFor(player, openSound, 1.0f, 0.9f);
    }
  }

  private void sendOpenState(Player player) {
    if (trapdoorLocation == null) return;
    TrapDoor open = (TrapDoor) plugin.getServer().createBlockData(Material.IRON_TRAPDOOR);
    open.setOpen(true);
    open.setHalf(Bisected.Half.BOTTOM);
    open.setFacing(BlockFace.NORTH);
    player.sendBlockChange(trapdoorLocation, open);
    Location above = trapdoorLocation.clone().add(0, 1, 0);
    player.sendBlockChange(above, above.getBlock().getBlockData());
  }

  /** Sends the closed-trapdoor fake block to {@code player}, undoing any open state. */
  public void closeFor(Player player) {
    if (trapdoorLocation == null) return;

    TrapDoor closed = (TrapDoor) plugin.getServer().createBlockData(Material.IRON_TRAPDOOR);
    closed.setOpen(false);
    closed.setHalf(Bisected.Half.BOTTOM);
    closed.setFacing(BlockFace.NORTH);
    player.sendBlockChange(trapdoorLocation, closed);
    Location above = trapdoorLocation.clone().add(0, 1, 0);
    player.sendBlockChange(above, plugin.getServer().createBlockData(Material.BARRIER));
  }

  /** Sets the trapdoor block location in config and reloads. Called by {@code /eden setbunker}. */
  public boolean setLocation(Location loc) {
    if (!plugin.getConfig().isConfigurationSection("bunker-entrance")) return false;

    plugin.getConfig().set("bunker-entrance.x", (double) loc.getBlockX() + 0.5);
    plugin.getConfig().set("bunker-entrance.y", (double) loc.getBlockY());
    plugin.getConfig().set("bunker-entrance.z", (double) loc.getBlockZ() + 0.5);
    plugin.getConfig().set("bunker-entrance.world", loc.getWorld().getName());
    plugin.saveConfig();
    reload();
    return true;
  }

  public boolean isConfigured() {
    return trapdoorLocation != null;
  }
}

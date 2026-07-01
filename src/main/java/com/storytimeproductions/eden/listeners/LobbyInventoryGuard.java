package com.storytimeproductions.eden.listeners;

import com.storytimeproductions.eden.Eden;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;

/**
 * Prevents unsolved lobby players from dropping items, rearranging their inventory, opening
 * containers, or attacking other players/entities.
 */
public class LobbyInventoryGuard implements Listener {

  private static final Set<Material> CONTAINER_BLOCKS =
      Set.of(
          Material.ANVIL,
          Material.BARREL,
          Material.BLAST_FURNACE,
          Material.BREWING_STAND,
          Material.CARTOGRAPHY_TABLE,
          Material.CAULDRON,
          Material.CHEST,
          Material.CHIPPED_ANVIL,
          Material.COMPOSTER,
          Material.CRAFTING_TABLE,
          Material.DAMAGED_ANVIL,
          Material.DISPENSER,
          Material.DROPPER,
          Material.ENCHANTING_TABLE,
          Material.FURNACE,
          Material.GRINDSTONE,
          Material.HOPPER,
          Material.JUKEBOX,
          Material.LAVA_CAULDRON,
          Material.LECTERN,
          Material.LOOM,
          Material.POWDER_SNOW_CAULDRON,
          Material.SMITHING_TABLE,
          Material.SMOKER,
          Material.STONECUTTER,
          Material.TRAPPED_CHEST,
          Material.WATER_CAULDRON);

  private static final Set<String> ALWAYS_ALLOWED_COMMANDS = Set.of("casino");

  private static final Set<String> UNLOCKED_COMMANDS =
      Set.of("spawn", "stquests", "stpets", "biometracker", "stcosmetics", "ststatus");

  private final Eden plugin;

  public LobbyInventoryGuard(Eden plugin) {
    this.plugin = plugin;
  }

  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onDrop(PlayerDropItemEvent event) {
    if (isLocked(event.getPlayer())) {
      event.setCancelled(true);
    }
  }

  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onInventoryClick(InventoryClickEvent event) {
    if (!(event.getWhoClicked() instanceof Player player)) return;
    if (!isLocked(player)) return;
    event.setCancelled(true);
  }

  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onInventoryDrag(InventoryDragEvent event) {
    if (!(event.getWhoClicked() instanceof Player player)) return;
    if (!isLocked(player)) return;
    event.setCancelled(true);
  }

  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onContainerInteract(PlayerInteractEvent event) {
    if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
    Block block = event.getClickedBlock();
    if (block == null) return;
    if (!CONTAINER_BLOCKS.contains(block.getType())) return;
    Player player = event.getPlayer();
    if (isInLobby(player) && !player.isOp()) {
      event.setCancelled(true);
    }
  }

  /**
   * Blocks non-op players from running commands in the lobby. Portal-unlocked players may use the
   * commands accessible from the StoryTime Guide.
   *
   * @param event the command preprocess event
   */
  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onCommand(PlayerCommandPreprocessEvent event) {
    Player player = event.getPlayer();
    if (!isInLobby(player) || player.isOp()) {
      return;
    }

    String label = event.getMessage().substring(1).split(" ")[0].toLowerCase();

    if (ALWAYS_ALLOWED_COMMANDS.contains(label)) {
      return;
    }

    if (plugin.getPuzzleManager().isPortalUnlocked(player) && UNLOCKED_COMMANDS.contains(label)) {
      return;
    }

    event.setCancelled(true);
    player.sendMessage(
        net.kyori.adventure.text.Component.text("Commands are disabled in the lobby.")
            .color(net.kyori.adventure.text.format.NamedTextColor.RED));
  }

  /**
   * Prevents players from breaking item frames in the lobby.
   *
   * @param event the hanging break event
   */
  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onHangingBreak(HangingBreakByEntityEvent event) {
    Entity remover = event.getRemover();
    if (!(remover instanceof Player player)) {
      return;
    }
    if (isInLobby(player) && !player.isOp()) {
      event.setCancelled(true);
    }
  }

  /**
   * Disables PVP and all player-dealt entity damage (including item frames) in the lobby.
   *
   * @param event the entity damage event
   */
  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onEntityDamage(EntityDamageByEntityEvent event) {
    if (!(event.getDamager() instanceof Player player)) return;
    if (isInLobby(player) && !player.isOp()) {
      event.setCancelled(true);
    }
  }

  /**
   * Prevents players from removing items from item frames in the lobby.
   *
   * @param event the interact entity event
   */
  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onInteractEntity(PlayerInteractEntityEvent event) {
    if (!(event.getRightClicked() instanceof ItemFrame)) {
      return;
    }
    Player player = event.getPlayer();
    if (isInLobby(player) && !player.isOp()) {
      event.setCancelled(true);
    }
  }

  /**
   * Prevents non-op players from opening iron doors in the lobby by right-clicking.
   *
   * @param event the interact event
   */
  /**
   * Prevents non-op players from adding or removing items from armor stands in the lobby.
   *
   * @param event the armor stand manipulate event
   */
  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
    Player player = event.getPlayer();
    if (isInLobby(player) && !player.isOp()) {
      event.setCancelled(true);
    }
  }

  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onIronDoorInteract(PlayerInteractEvent event) {
    if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
    Block block = event.getClickedBlock();
    if (block == null) return;
    Material type = block.getType();
    if (type != Material.IRON_DOOR && type != Material.IRON_TRAPDOOR) return;
    Player player = event.getPlayer();
    if (isInLobby(player)) {
      event.setCancelled(true);
    }
  }

  /**
   * After any block interaction in the lobby, re-sends all per-player fake block states 1 tick
   * later so Paper's post-interaction resync (which reveals the real world block) never wins.
   */
  @EventHandler(priority = EventPriority.MONITOR)
  public void onBlockInteractResync(PlayerInteractEvent event) {
    Action action = event.getAction();
    if (action != Action.RIGHT_CLICK_BLOCK && action != Action.LEFT_CLICK_BLOCK) return;
    // When left-clicking while holding an EDEN tool, the break handler owns the fake-block
    // state — skipping resync here prevents it from overriding the shovel's fake-air sequence.
    if (action == Action.LEFT_CLICK_BLOCK
        && plugin.getItemRegistry().identify(event.getPlayer().getInventory().getItemInMainHand())
            != null) return;
    Player player = event.getPlayer();
    if (!isInLobby(player)) return;

    for (long delay : new long[] {1L, 2L}) {
      plugin
          .getServer()
          .getScheduler()
          .runTaskLater(
              plugin,
              () -> {
                if (!player.isOnline()) return;
                plugin.getAdventureBreakListener().applyBreakableStates(player);
                plugin.getBunkerRevealManager().syncStateFor(player);
                plugin.getActivationPanel().resyncDoorFor(player);
              },
              delay);
    }
  }

  private boolean isInLobby(Player player) {
    String lobby =
        plugin
            .getConfig()
            .getString(
                "settings.lobby-world",
                plugin.getConfig().getString("portal-trigger.world", "lobby"));
    return player.getWorld().getName().equals(lobby);
  }

  private boolean isLocked(Player player) {
    String lobby =
        plugin
            .getConfig()
            .getString(
                "portal-trigger.world",
                plugin.getConfig().getString("settings.lobby-world", "lobby"));
    return player.getWorld().getName().equals(lobby)
        && !plugin.getPuzzleManager().isPortalUnlocked(player);
  }
}

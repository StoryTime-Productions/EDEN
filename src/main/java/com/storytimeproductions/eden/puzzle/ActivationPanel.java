package com.storytimeproductions.eden.puzzle;

import com.storytimeproductions.eden.Eden;
import com.storytimeproductions.eden.items.EdenItem;
import com.storytimeproductions.eden.sound.SoundEngine;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Manages the three-slot activation panel in front of the pressurized door.
 *
 * <p>Players right-click the north face of each pedestal block while holding a clue item. The item
 * is taken from their inventory and displayed on the face as a per-player {@link ItemDisplay}
 * entity. Once all three slots are filled the sequence is evaluated: correct order triggers success
 * and opens the iron door per-player; wrong order returns every item and clears the displays.
 */
public class ActivationPanel implements Listener {

  private static final int SLOT_COUNT = 3;
  private static final Set<EdenItem> CLUE_ITEMS =
      EnumSet.of(EdenItem.VOSS_LEAF, EdenItem.PARK_WAVE, EdenItem.REYES_FLAME);

  private final Eden plugin;

  // Loaded from config
  private EdenItem[] correctOrder; // correctOrder[i] = item that must go in slot i
  private Location[] slotLocations; // integer block locations for exact matching
  private String[] toneSound;
  private String failSound;
  private String successSound;
  private String doorSound;
  private Location doorLowerLoc;
  private BlockFace doorFacing = BlockFace.NORTH;

  // Per-player state — stores the actual ItemStack taken from the player's hand
  private final Map<UUID, ItemStack[]> playerSlots = new HashMap<>();
  private final Map<UUID, ItemDisplay[]> playerDisplays = new HashMap<>();

  public ActivationPanel(Eden plugin) {
    this.plugin = plugin;
    reload();
  }

  public void reload() {
    ConfigurationSection cfg = plugin.getConfig().getConfigurationSection("activation-panel");
    if (cfg == null) return;

    String worldName = cfg.getString("world", "lobby");
    failSound = cfg.getString("fail-sound", SoundEngine.PUZZLE_FAIL);
    successSound = cfg.getString("success-sound", SoundEngine.PUZZLE_SUCCESS);
    doorSound = cfg.getString("door-sound", SoundEngine.PUZZLE_DOOR_OPEN);

    String facingStr = cfg.getString("door-facing", "NORTH");
    try {
      doorFacing = BlockFace.valueOf(facingStr);
    } catch (IllegalArgumentException e) {
      doorFacing = BlockFace.NORTH;
    }

    List<?> doorLoc = cfg.getList("door-location");
    if (doorLoc != null && doorLoc.size() >= 3) {
      World world = plugin.getServer().getWorld(worldName);
      double dx = ((Number) doorLoc.get(0)).doubleValue();
      double dy = ((Number) doorLoc.get(1)).doubleValue();
      double dz = ((Number) doorLoc.get(2)).doubleValue();
      doorLowerLoc = new Location(world, dx, dy, dz);
    }

    ConfigurationSection slotsCfg = cfg.getConfigurationSection("slots");
    if (slotsCfg == null) return;

    correctOrder = new EdenItem[SLOT_COUNT];
    slotLocations = new Location[SLOT_COUNT];
    toneSound = new String[SLOT_COUNT];

    for (String key : slotsCfg.getKeys(false)) {
      int idx;
      try {
        idx = Integer.parseInt(key) - 1;
      } catch (NumberFormatException e) {
        continue;
      }
      if (idx < 0 || idx >= SLOT_COUNT) continue;

      ConfigurationSection slot = slotsCfg.getConfigurationSection(key);
      if (slot == null) continue;

      List<?> loc = slot.getList("location");
      if (loc == null || loc.size() < 3) continue;

      double x = ((Number) loc.get(0)).doubleValue();
      double y = ((Number) loc.get(1)).doubleValue();
      double z = ((Number) loc.get(2)).doubleValue();
      World world = plugin.getServer().getWorld(worldName);
      slotLocations[idx] = new Location(world, x, y, z);

      String itemKey = slot.getString("accepts-item");
      try {
        correctOrder[idx] = EdenItem.valueOf(itemKey);
      } catch (IllegalArgumentException e) {
        plugin.getLogger().warning("Invalid accepts-item in slot " + key + ": " + itemKey);
      }
      toneSound[idx] = slot.getString("tone-sound", "");
    }
  }

  /**
   * Called by {@link com.storytimeproductions.eden.listeners.PanelInteractListener} when a player
   * right-clicks a block. Returns true if the interaction was handled.
   */
  public boolean handleInteraction(Player player, Location clickedBlock, BlockFace face) {
    if (face != BlockFace.NORTH) return false;
    if (plugin.getPuzzleManager().isPanelSolved(player)) return false;

    int slotIdx = getSlotIndex(clickedBlock);
    if (slotIdx < 0) return false;

    ItemStack[] slots =
        playerSlots.computeIfAbsent(player.getUniqueId(), k -> new ItemStack[SLOT_COUNT]);
    ItemDisplay[] displays =
        playerDisplays.computeIfAbsent(player.getUniqueId(), k -> new ItemDisplay[SLOT_COUNT]);

    EdenItem held = plugin.getItemRegistry().identify(player.getInventory().getItemInMainHand());

    // Right-click with empty/non-clue hand: retrieve the item from this slot, if any
    if (held == null || !CLUE_ITEMS.contains(held)) {
      if (slots[slotIdx] != null) {
        player.getInventory().addItem(slots[slotIdx]);
        slots[slotIdx] = null;
        if (displays[slotIdx] != null) {
          player.hideEntity(plugin, displays[slotIdx]);
          displays[slotIdx].remove();
          displays[slotIdx] = null;
        }
        return true;
      }
      return false;
    }

    // Replace any item already in this slot
    if (slots[slotIdx] != null) {
      player.getInventory().addItem(slots[slotIdx]);
      if (displays[slotIdx] != null) {
        player.hideEntity(plugin, displays[slotIdx]);
        displays[slotIdx].remove();
        displays[slotIdx] = null;
      }
    }

    // Take one item from the player's hand (store the exact stack for later return)
    ItemStack handItem = player.getInventory().getItemInMainHand().asOne();
    ItemStack hand = player.getInventory().getItemInMainHand();
    if (hand.getAmount() > 1) {
      hand.setAmount(hand.getAmount() - 1);
    } else {
      player.getInventory().setItemInMainHand(null);
    }

    slots[slotIdx] = handItem;

    // Evaluate order before spawning the display so we never show+remove in the same tick.
    // If all slots are now filled and the order is wrong, skip spawning and go straight to fail.
    boolean allFilled = true;
    for (ItemStack item : slots) {
      if (item == null) {
        allFilled = false;
        break;
      }
    }

    boolean correct = false;
    if (allFilled) {
      correct = true;
      for (int i = 0; i < SLOT_COUNT; i++) {
        if (plugin.getItemRegistry().identify(slots[i]) != correctOrder[i]) {
          correct = false;
          break;
        }
      }
    }

    if (allFilled && !correct) {
      failSequence(player, slots, displays);
      return true;
    }

    displays[slotIdx] = spawnDisplay(player, slotIdx, handItem);

    if (toneSound[slotIdx] != null && !toneSound[slotIdx].isEmpty()) {
      plugin.getSoundEngine().playFor(player, toneSound[slotIdx], 0.8f, 1.0f);
    }

    if (allFilled) {
      completeSequence(player, slots, displays);
    }

    return true;
  }

  private void failSequence(Player player, ItemStack[] slots, ItemDisplay[] displays) {
    int correctCount = 0;
    for (int i = 0; i < SLOT_COUNT; i++) {
      if (slots[i] != null && plugin.getItemRegistry().identify(slots[i]) == correctOrder[i]) {
        correctCount++;
      }
    }

    for (ItemStack item : slots) {
      if (item != null) player.getInventory().addItem(item);
    }
    for (int i = 0; i < SLOT_COUNT; i++) {
      if (displays[i] != null) {
        player.hideEntity(plugin, displays[i]);
        displays[i].remove();
        displays[i] = null;
      }
    }
    playerSlots.remove(player.getUniqueId());
    playerDisplays.remove(player.getUniqueId());

    plugin.getSoundEngine().playFor(player, failSound, 1.0f, 1.0f);
    player.sendMessage(
        Component.text(
                "  ☒ Incorrect order. ["
                    + correctCount
                    + "/"
                    + SLOT_COUNT
                    + "] The items are returned.")
            .color(NamedTextColor.RED));
  }

  private void completeSequence(Player player, ItemStack[] slots, ItemDisplay[] displays) {
    // Remove displays and clear state — the door opening is the reward
    for (int i = 0; i < SLOT_COUNT; i++) {
      if (displays[i] != null) {
        displays[i].remove();
        displays[i] = null;
      }
    }
    playerSlots.remove(player.getUniqueId());
    playerDisplays.remove(player.getUniqueId());

    plugin.getPuzzleManager().markPanelSolved(player);

    plugin.getSoundEngine().playFor(player, successSound, 1.0f, 1.0f);
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              plugin.getSoundEngine().playFor(player, doorSound, 1.2f, 0.9f);
              openDoorFor(player);
              spawnDepressurizationParticles(player);
              plugin.getCorridorDisplayManager().showFor(player);
            },
            30L);

    player.sendMessage(Component.empty());
    player.sendMessage(Component.text("  The door yields.").color(NamedTextColor.WHITE));
    player.sendMessage(Component.empty());
  }

  @EventHandler
  public void onPlayerJoin(PlayerJoinEvent event) {
    restoreDoorState(event.getPlayer(), 40L);
  }

  @EventHandler
  public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
    Player player = event.getPlayer();
    String lobbyWorld =
        plugin
            .getConfig()
            .getString(
                "portal-trigger.world",
                plugin.getConfig().getString("settings.lobby-world", "lobby"));
    if (player.getWorld().getName().equals(lobbyWorld)) {
      // Portal-unlocked players already heard the door sound on first completion —
      // send the open update early (1 tick) before chunks render so the client sees
      // the door as already-open rather than playing a closed→open transition sound.
      long delay = plugin.getPuzzleManager().isPortalUnlocked(player) ? 1L : 5L;
      restoreDoorState(player, delay);
    }
  }

  private void restoreDoorState(Player player, long delayTicks) {
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              if (!player.isOnline()) return;
              if (plugin.getPuzzleManager().isPanelSolved(player)) {
                openDoorFor(player);
                // Suppress both the vanilla block sound (from sendBlockChange) and the
                // custom creak (storytime:puzzle.door_open) — the door was already opened
                // during the original puzzle completion and should be silent on restoration.
                player.stopSound(Sound.BLOCK_IRON_DOOR_OPEN, SoundCategory.BLOCKS);
                plugin.getSoundEngine().stop(player, SoundEngine.PUZZLE_DOOR_OPEN);
              } else {
                closeDoorFor(player);
              }
            },
            delayTicks);
  }

  @EventHandler
  public void onPlayerQuit(PlayerQuitEvent event) {
    Player player = event.getPlayer();
    UUID uuid = player.getUniqueId();
    ItemStack[] slots = playerSlots.remove(uuid);
    ItemDisplay[] displays = playerDisplays.remove(uuid);

    if (displays != null) {
      for (ItemDisplay d : displays) {
        if (d != null) {
          player.hideEntity(plugin, d);
          d.remove();
        }
      }
    }
    // Drop any placed items at the player's location so they are not lost
    if (slots != null) {
      for (ItemStack item : slots) {
        if (item != null) {
          player.getWorld().dropItemNaturally(player.getLocation(), item);
        }
      }
    }
  }

  private void openDoorFor(Player player) {
    sendDoorState(player, true);
  }

  public void closeDoorFor(Player player) {
    sendDoorState(player, false);
  }

  /** Re-sends the correct door state for {@code player} immediately, without sound or delay. */
  public void resyncDoorFor(Player player) {
    if (plugin.getPuzzleManager().isPanelSolved(player)) {
      openDoorFor(player);
    } else {
      closeDoorFor(player);
    }
  }

  private void sendDoorState(Player player, boolean open) {
    if (doorLowerLoc == null) return;
    Location upper = doorLowerLoc.clone().add(0, 1, 0);

    Door lowerData = (Door) plugin.getServer().createBlockData(Material.IRON_DOOR);
    lowerData.setFacing(doorFacing);
    lowerData.setHalf(Bisected.Half.BOTTOM);
    lowerData.setOpen(open);
    player.sendBlockChange(doorLowerLoc, lowerData);

    Door upperData = (Door) plugin.getServer().createBlockData(Material.IRON_DOOR);
    upperData.setFacing(doorFacing);
    upperData.setHalf(Bisected.Half.TOP);
    upperData.setOpen(open);
    player.sendBlockChange(upper, upperData);
  }

  private ItemDisplay spawnDisplay(Player player, int slotIdx, ItemStack item) {
    if (slotLocations == null || slotLocations[slotIdx] == null) return null;
    Location blockLoc = slotLocations[slotIdx];
    World world = blockLoc.getWorld();
    if (world == null) return null;

    // Centre of north face: x+0.5, y+0.5, z (block's minimum-Z face) minus a hair
    Location displayLoc =
        new Location(
            world,
            Math.floor(blockLoc.getX()) + 0.5,
            Math.floor(blockLoc.getY()) + 0.5,
            Math.floor(blockLoc.getZ()) - 0.07);

    // 180° rotation around Y so the item face points north (visible from the north side)
    Quaternionf leftRot = new Quaternionf(0f, 1f, 0f, 0f);

    ItemDisplay display =
        world.spawn(
            displayLoc,
            ItemDisplay.class,
            d -> {
              d.setItemStack(item);
              d.setBillboard(Display.Billboard.FIXED);
              d.setTransformation(
                  new Transformation(
                      new Vector3f(0f, 0f, 0f),
                      leftRot,
                      new Vector3f(0.5f, 0.5f, 0.5f),
                      new Quaternionf()));
              d.setVisibleByDefault(false);
              d.setPersistent(false);
            });

    player.showEntity(plugin, display);
    return display;
  }

  private void spawnDepressurizationParticles(Player player) {
    if (doorLowerLoc == null) return;
    World world = doorLowerLoc.getWorld();
    if (world == null) return;

    // North face of the door: z-1, spanning the door width and height
    double x = doorLowerLoc.getBlockX() + 0.5;
    double baseY = doorLowerLoc.getBlockY();
    double z = doorLowerLoc.getBlockZ() - 0.2;

    new org.bukkit.scheduler.BukkitRunnable() {
      int ticks = 0;

      @Override
      public void run() {
        if (ticks >= 60) {
          cancel();
          return;
        }
        for (int i = 0; i < 6; i++) {
          double offsetX = (Math.random() - 0.5) * 1.2;
          double offsetY = Math.random() * 1.8;
          player.spawnParticle(
              Particle.CAMPFIRE_COSY_SMOKE,
              x + offsetX,
              baseY + offsetY,
              z,
              1,
              0.0,
              0.0,
              0.0,
              0.02);
        }
        ticks += 2;
      }
    }.runTaskTimer(plugin, 0L, 2L);
  }

  private int getSlotIndex(Location loc) {
    if (slotLocations == null) return -1;
    for (int i = 0; i < SLOT_COUNT; i++) {
      Location s = slotLocations[i];
      if (s == null) continue;
      if (s.getWorld() != null
          && s.getWorld().equals(loc.getWorld())
          && s.getBlockX() == loc.getBlockX()
          && s.getBlockY() == loc.getBlockY()
          && s.getBlockZ() == loc.getBlockZ()) {
        return i;
      }
    }
    return -1;
  }
}

package com.storytimeproductions.eden.puzzle;

import com.storytimeproductions.eden.Eden;
import com.storytimeproductions.eden.items.EdenItem;
import com.storytimeproductions.eden.npc.NpcManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.scheduler.BukkitTask;

/**
 * Updates the lodestone on each player's EDEN Compass every 40 ticks to point at the next unmet
 * story objective. Targets are read from {@code compass-targets} in config, evaluated in order —
 * the compass points at the first target whose condition is not yet satisfied.
 *
 * <p>Supported conditions:
 *
 * <ul>
 *   <li>{@code npc-stage:<id>:<min>} — player's NPC stage for {@code id} is at least {@code min}
 *   <li>{@code has-clue:<id>} — player has found clue {@code id}
 *   <li>{@code clue-count:<n>} — player has found at least {@code n} clues
 *   <li>{@code has-received-item:<itemKey>} — player has been given that EDEN item at least once
 *   <li>{@code portal-unlocked} — player has unlocked the portal
 * </ul>
 */
public class CompassManager implements Listener {

  private final Eden plugin;
  private final List<CompassTarget> targets = new ArrayList<>();
  private final List<NpcHighlightRule> highlightRules = new ArrayList<>();

  // Per-player active blink tasks: playerUuid -> npcId -> task
  private final Map<UUID, Map<String, BukkitTask>> blinkTasks = new HashMap<>();

  // Blink chat cooldown: playerUuid -> npcId -> last-sent epoch-ms
  private final Map<UUID, Map<String, Long>> blinkChatCooldown = new HashMap<>();
  private static final long BLINK_CHAT_COOLDOWN_MS = 60_000L;

  // Golimarr damage hint: count separate incidents (gap ≥ 3 s counts as a new incident).
  // On peaceful the server runs in peaceful so we count incidents rather than raw damage.
  private final Map<UUID, Integer> golimarrIncidentCount = new HashMap<>();
  private final Map<UUID, Long> golimarrLastIncidentMs = new HashMap<>();
  private static final int GOLIMARR_INCIDENT_THRESHOLD = 4;
  private static final long GOLIMARR_INCIDENT_GAP_MS = 3_000L;

  public CompassManager(Eden plugin) {
    this.plugin = plugin;
    reload();
  }

  public void reload() {
    targets.clear();
    ConfigurationSection section = plugin.getConfig().getConfigurationSection("compass-targets");
    if (section == null) return;

    // Collect and sort by the explicit `order` field so insertion order in YAML doesn't matter.
    List<CompassTarget> loaded = new ArrayList<>();
    for (String id : section.getKeys(false)) {
      ConfigurationSection t = section.getConfigurationSection(id);
      if (t == null) continue;
      int order = t.getInt("order", Integer.MAX_VALUE);
      String label = t.getString("label", id);
      String condition = t.getString("condition", "");
      String world =
          t.getString("world", plugin.getConfig().getString("settings.lobby-world", "lobby"));
      double x = t.getDouble("x", 0);
      double y = t.getDouble("y", 64);
      double z = t.getDouble("z", 0);
      String hint = t.getString("hint", "");
      loaded.add(new CompassTarget(id, order, label, condition, hint, world, x, y, z));
    }
    loaded.sort((a, b) -> Integer.compare(a.order(), b.order()));
    targets.addAll(loaded);

    loadHighlightRules();
  }

  private void loadHighlightRules() {
    // Cancel any running blink tasks before clearing rules
    for (Map<String, BukkitTask> playerTasks : blinkTasks.values()) {
      for (BukkitTask task : playerTasks.values()) task.cancel();
    }
    blinkTasks.clear();
    blinkChatCooldown.clear();

    highlightRules.clear();
    List<Map<?, ?>> list = plugin.getConfig().getMapList("npc-highlights");
    for (Map<?, ?> map : list) {
      String npcId = (String) map.get("npc");
      if (npcId == null) continue;
      String condition = map.containsKey("condition") ? (String) map.get("condition") : "";
      String stopCondition =
          map.containsKey("stop-condition") ? (String) map.get("stop-condition") : "";
      String nearTargetId = map.containsKey("near-target") ? (String) map.get("near-target") : "";
      double nearRadius =
          map.containsKey("near-radius") ? ((Number) map.get("near-radius")).doubleValue() : 20.0;
      String missingItem = map.containsKey("missing-item") ? (String) map.get("missing-item") : "";
      String chatMessage = map.containsKey("chat-message") ? (String) map.get("chat-message") : "";
      highlightRules.add(
          new NpcHighlightRule(
              npcId, condition, stopCondition, nearTargetId, nearRadius, missingItem, chatMessage));
    }
  }

  public void startUpdateTask() {
    plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 20L, 40L);
    // Send an action-bar hint every ~45 seconds when the player isn't in dialogue.
    plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickHints, 200L, 900L);
  }

  private void tickHints() {
    String lobbyWorld =
        plugin
            .getConfig()
            .getString(
                "settings.lobby-world",
                plugin.getConfig().getString("portal-trigger.world", "lobby"));
    for (Player player : plugin.getServer().getOnlinePlayers()) {
      if (!player.getWorld().getName().equals(lobbyWorld)) continue;
      if (plugin.getDialogueManager().isInDialogue(player.getUniqueId())) continue;
      if (plugin.getPuzzleManager().isPanelSolved(player)) continue;
      String hint = resolveHint(player);
      if (hint == null || hint.isEmpty()) continue;
      player.sendActionBar(
          Component.text(hint).color(NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, true));
    }
  }

  private String resolveHint(Player player) {
    PuzzleManager pm = plugin.getPuzzleManager();
    for (CompassTarget target : targets) {
      if (!conditionMet(player, pm, target.condition())) {
        return target.hint();
      }
    }
    return null;
  }

  private void tick() {
    String lobbyWorld =
        plugin
            .getConfig()
            .getString(
                "settings.lobby-world",
                plugin.getConfig().getString("portal-trigger.world", "lobby"));
    for (Player player : plugin.getServer().getOnlinePlayers()) {
      if (!player.getWorld().getName().equals(lobbyWorld)) continue;
      Location target = resolveTarget(player);
      updateCompassInInventory(player, target);
      evaluateHighlights(player);
    }
  }

  private void evaluateHighlights(Player player) {
    if (highlightRules.isEmpty()) return;
    PuzzleManager pm = plugin.getPuzzleManager();
    NpcManager npcManager = plugin.getNpcManager();
    for (NpcHighlightRule rule : highlightRules) {
      if (isHighlightActive(player, pm, rule)) {
        startBlinkBurst(player, rule.npcId(), npcManager, rule.chatMessage());
      }
    }
  }

  private boolean isHighlightActive(Player player, PuzzleManager pm, NpcHighlightRule rule) {
    // Stop condition gates everything
    if (!rule.stopCondition().isEmpty() && conditionMet(player, pm, rule.stopCondition())) {
      return false;
    }
    // Must satisfy explicit condition if one is set
    if (!rule.condition().isEmpty() && !conditionMet(player, pm, rule.condition())) {
      return false;
    }
    // Proximity check: player must be within near-radius of the named compass target's coords
    if (!rule.nearTargetId().isEmpty()) {
      CompassTarget near =
          targets.stream().filter(t -> t.id().equals(rule.nearTargetId())).findFirst().orElse(null);
      if (near == null) return false;
      World world = plugin.getServer().getWorld(near.world());
      if (world == null || !player.getWorld().equals(world)) return false;
      double dx = player.getX() - near.x();
      double dy = player.getY() - near.y();
      double dz = player.getZ() - near.z();
      if (dx * dx + dy * dy + dz * dz > rule.nearRadius() * rule.nearRadius()) return false;
    }
    // Missing-item check: only highlight if the player has NOT yet received this item
    if (!rule.missingItem().isEmpty() && pm.hasReceivedItem(player, rule.missingItem())) {
      return false;
    }
    return true;
  }

  /**
   * Starts a per-player blink burst for the given NPC: glow toggles every 10 ticks for 3 full
   * cycles (60 ticks / 3 seconds), then stops. Does nothing if a burst is already running for this
   * player+NPC pair. Sends {@code chatMessage} once per minute when a fresh burst starts.
   */
  private void startBlinkBurst(
      Player player, String npcId, NpcManager npcManager, String chatMessage) {
    Map<String, BukkitTask> playerTasks =
        blinkTasks.computeIfAbsent(player.getUniqueId(), k -> new HashMap<>());
    if (playerTasks.containsKey(npcId)) return; // already blinking for this player

    // Send the narrative chat hint at most once per minute per NPC per player
    if (chatMessage != null && !chatMessage.isEmpty()) {
      Map<String, Long> cooldowns =
          blinkChatCooldown.computeIfAbsent(player.getUniqueId(), k -> new HashMap<>());
      long now = System.currentTimeMillis();
      Long lastSent = cooldowns.get(npcId);
      if (lastSent == null || now - lastSent >= BLINK_CHAT_COOLDOWN_MS) {
        cooldowns.put(npcId, now);
        player.sendMessage(Component.empty());
        player.sendMessage(
            Component.text(chatMessage)
                .color(NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, true));
      }
    }

    final int[] elapsed = {0};
    UUID playerId = player.getUniqueId();
    BukkitTask task =
        plugin
            .getServer()
            .getScheduler()
            .runTaskTimer(
                plugin,
                () -> {
                  Player p = plugin.getServer().getPlayer(playerId);
                  if (p == null || !p.isOnline()) {
                    cancelBlinkTask(playerId, npcId);
                    return;
                  }
                  boolean on = (elapsed[0] % 2 == 0);
                  npcManager.highlightNpc(p, npcId, on);
                  elapsed[0]++;
                  if (elapsed[0] >= 6) { // 6 half-cycles × 10 ticks = 3 seconds
                    npcManager.highlightNpc(p, npcId, false);
                    cancelBlinkTask(playerId, npcId);
                  }
                },
                0L,
                10L);
    playerTasks.put(npcId, task);
  }

  /**
   * Counts distinct damage incidents per player. On peaceful the player regenerates quickly, so we
   * track incidents (gap ≥ 3 s = new incident) instead of raw damage totals. After
   * GOLIMARR_INCIDENT_THRESHOLD incidents without PARK_WAVE, a chat hint to visit Golimarr is sent.
   */
  @EventHandler
  public void onPlayerDamage(EntityDamageEvent event) {
    if (!(event.getEntity() instanceof Player player)) return;
    if (event.getFinalDamage() <= 0) return;

    String lobbyWorld =
        plugin
            .getConfig()
            .getString(
                "settings.lobby-world",
                plugin.getConfig().getString("portal-trigger.world", "lobby"));
    if (!player.getWorld().getName().equals(lobbyWorld)) return;
    if (plugin.getPuzzleManager().hasReceivedItem(player, "PARK_WAVE")) return;

    // Only trigger near the south border tower
    CompassTarget borderTarget =
        targets.stream().filter(t -> t.id().equals("border-tower")).findFirst().orElse(null);
    if (borderTarget != null) {
      World borderWorld = plugin.getServer().getWorld(borderTarget.world());
      if (borderWorld == null || !player.getWorld().equals(borderWorld)) return;
      double dx = player.getX() - borderTarget.x();
      double dz = player.getZ() - borderTarget.z();
      if (dx * dx + dz * dz > 100.0) return; // 10-block horizontal radius (ignore Y)
    }

    UUID uuid = player.getUniqueId();
    long now = System.currentTimeMillis();

    // Count distinct incidents (≥3 s gap from last)
    Long lastMs = golimarrLastIncidentMs.get(uuid);
    if (lastMs == null || now - lastMs >= GOLIMARR_INCIDENT_GAP_MS) {
      golimarrLastIncidentMs.put(uuid, now);
      int count = golimarrIncidentCount.getOrDefault(uuid, 0) + 1;
      golimarrIncidentCount.put(uuid, count);

      if (count >= GOLIMARR_INCIDENT_THRESHOLD) {
        golimarrIncidentCount.put(uuid, 0);
        player.sendMessage(Component.empty());
        player.sendMessage(
            Component.text(
                    "That stretch hits hard. Golimarr's been through that area before"
                        + " — might be worth talking to him.")
                .color(NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, true));
        NpcManager npcManager = plugin.getNpcManager();
        if (npcManager != null) {
          startBlinkBurst(player, "laurenz", npcManager, "");
        }
      }
    }
  }

  private void cancelBlinkTask(UUID playerId, String npcId) {
    Map<String, BukkitTask> playerTasks = blinkTasks.get(playerId);
    if (playerTasks == null) return;
    BukkitTask task = playerTasks.remove(npcId);
    if (task != null && !task.isCancelled()) task.cancel();
    if (playerTasks.isEmpty()) blinkTasks.remove(playerId);
  }

  private Location resolveTarget(Player player) {
    PuzzleManager pm = plugin.getPuzzleManager();
    for (CompassTarget target : targets) {
      if (!conditionMet(player, pm, target.condition())) {
        World world = plugin.getServer().getWorld(target.world());
        if (world == null) return null;
        return new Location(world, target.x(), target.y(), target.z());
      }
    }
    return null; // all objectives complete — leave compass at last pointing position
  }

  private boolean conditionMet(Player player, PuzzleManager pm, String condition) {
    if (condition == null || condition.isEmpty()) return false;

    if (condition.startsWith("npc-stage:")) {
      String[] parts = condition.substring(10).split(":");
      if (parts.length < 2) return false;
      try {
        int required = Integer.parseInt(parts[1]);
        return pm.getNpcStage(player, parts[0]) >= required;
      } catch (NumberFormatException e) {
        return false;
      }
    }

    if (condition.startsWith("has-clue:")) {
      return pm.hasClue(player, condition.substring(9));
    }

    if (condition.startsWith("has-received-item:")) {
      return pm.hasReceivedItem(player, condition.substring(18));
    }

    if (condition.startsWith("clue-count:")) {
      try {
        int required = Integer.parseInt(condition.substring(11));
        return pm.clueCount(player) >= required;
      } catch (NumberFormatException e) {
        return false;
      }
    }

    if ("portal-unlocked".equals(condition)) {
      return pm.isPortalUnlocked(player);
    }

    return false;
  }

  private void updateCompassInInventory(Player player, Location target) {
    if (target == null) return;
    var inv = player.getInventory();
    for (int slot = 0; slot < inv.getSize(); slot++) {
      ItemStack stack = inv.getItem(slot);
      if (plugin.getItemRegistry().identify(stack) != EdenItem.EDEN_COMPASS) continue;

      CompassMeta meta = (CompassMeta) stack.getItemMeta();
      meta.setLodestone(target);
      meta.setLodestoneTracked(false);
      stack.setItemMeta(meta);
      inv.setItem(slot, stack);
      break;
    }
  }

  /**
   * Updates the x/y/z/world for a named compass target in the live config and reloads. Called by
   * the {@code /eden setcompass <id>} command.
   */
  public boolean setTargetPosition(String id, Location loc) {
    String base = "compass-targets." + id;
    if (!plugin.getConfig().isConfigurationSection(base)) return false;

    plugin.getConfig().set(base + ".x", loc.getX());
    plugin.getConfig().set(base + ".y", loc.getY());
    plugin.getConfig().set(base + ".z", loc.getZ());
    plugin.getConfig().set(base + ".world", loc.getWorld().getName());
    plugin.saveConfig();
    reload();
    return true;
  }

  public List<CompassTarget> getTargets() {
    return targets;
  }

  public record CompassTarget(
      String id,
      int order,
      String label,
      String condition,
      String hint,
      String world,
      double x,
      double y,
      double z) {}

  /**
   * A rule that causes an NPC to blink (glow on/off) for a specific player when conditions are met.
   *
   * @param npcId config key of the NPC to highlight
   * @param condition optional condition (same syntax as compass-target conditions) that must be met
   * @param stopCondition optional condition that, when met, prevents the highlight entirely
   * @param nearTargetId optional compass-target id whose coords are used for proximity check
   * @param nearRadius radius in blocks for the proximity check (only used if nearTargetId is set)
   * @param missingItem optional EDEN item key — highlight only if player has NOT received this item
   * @param chatMessage optional chat line sent once per minute (italic gray) when a burst starts
   */
  public record NpcHighlightRule(
      String npcId,
      String condition,
      String stopCondition,
      String nearTargetId,
      double nearRadius,
      String missingItem,
      String chatMessage) {}
}

package com.storytimeproductions.eden.puzzle;

import com.storytimeproductions.eden.Eden;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** Tracks per-player puzzle progress and persists it to YAML files. */
public class PuzzleManager {

  private final Eden plugin;
  private final File playersDir;
  private final Map<UUID, PlayerPuzzleState> states = new HashMap<>();

  public PuzzleManager(Eden plugin) {
    this.plugin = plugin;
    this.playersDir = new File(plugin.getDataFolder(), "players");
    this.playersDir.mkdirs();
  }

  public PlayerPuzzleState getState(Player player) {
    return states.computeIfAbsent(player.getUniqueId(), id -> load(id));
  }

  public void markClueFound(Player player, String clueId) {
    getState(player).foundClues().add(clueId);
    save(player.getUniqueId());
  }

  public boolean hasClue(Player player, String clueId) {
    return getState(player).foundClues().contains(clueId);
  }

  public int clueCount(Player player) {
    return getState(player).foundClues().size();
  }

  public boolean isPanelSolved(Player player) {
    return getState(player).panelSolved();
  }

  public void markPanelSolved(Player player) {
    getState(player).setPanelSolved(true);
    save(player.getUniqueId());
  }

  public boolean isPortalUnlocked(Player player) {
    return getState(player).portalUnlocked();
  }

  public void unlockPortal(Player player) {
    getState(player).setPortalUnlocked(true);
    save(player.getUniqueId());
  }

  public boolean hasReceivedItem(Player player, String itemKey) {
    return getState(player).givenItems().contains(itemKey);
  }

  public void markItemGiven(Player player, String itemKey) {
    getState(player).givenItems().add(itemKey);
    save(player.getUniqueId());
  }

  public boolean hasCompletedExchange(Player player, String exchangeId) {
    return getState(player).completedExchanges().contains(exchangeId);
  }

  public void completeExchange(Player player, String exchangeId) {
    getState(player).completedExchanges().add(exchangeId);
    save(player.getUniqueId());
  }

  public int getNpcStage(Player player, String npcId) {
    return getState(player).npcStages().getOrDefault(npcId, 0);
  }

  public void advanceNpcStage(Player player, String npcId, int maxStage) {
    PlayerPuzzleState state = getState(player);
    int current = state.npcStages().getOrDefault(npcId, 0);
    if (current < maxStage - 1) {
      state.npcStages().put(npcId, current + 1);
      save(player.getUniqueId());
    }
  }

  public boolean hasUsedBreakable(Player player, String blockId) {
    return getState(player).usedBreakables().contains(blockId);
  }

  public void markBreakableUsed(Player player, String blockId) {
    getState(player).usedBreakables().add(blockId);
    save(player.getUniqueId());
  }

  public void resetPlayer(UUID uuid) {
    states.remove(uuid);
    File file = new File(playersDir, uuid + ".yml");
    if (file.exists()) file.delete();
  }

  public void saveAll() {
    for (UUID uuid : states.keySet()) {
      save(uuid);
    }
  }

  private PlayerPuzzleState load(UUID uuid) {
    File file = new File(playersDir, uuid + ".yml");
    if (!file.exists()) return new PlayerPuzzleState();

    YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
    PlayerPuzzleState state = new PlayerPuzzleState();
    state.foundClues().addAll(cfg.getStringList("found-clues"));
    state.givenItems().addAll(cfg.getStringList("given-items"));
    state.completedExchanges().addAll(cfg.getStringList("completed-exchanges"));
    state.usedBreakables().addAll(cfg.getStringList("used-breakables"));
    state.setPanelSolved(cfg.getBoolean("panel-solved", false));
    state.setPortalUnlocked(cfg.getBoolean("portal-unlocked", false));

    if (cfg.isConfigurationSection("npc-stages")) {
      for (String npcId : cfg.getConfigurationSection("npc-stages").getKeys(false)) {
        state.npcStages().put(npcId, cfg.getInt("npc-stages." + npcId, 0));
      }
    }
    return state;
  }

  private void save(UUID uuid) {
    File file = new File(playersDir, uuid + ".yml");
    YamlConfiguration cfg = new YamlConfiguration();
    PlayerPuzzleState state = states.get(uuid);
    if (state == null) return;

    cfg.set("found-clues", state.foundClues().stream().toList());
    cfg.set("given-items", state.givenItems().stream().toList());
    cfg.set("completed-exchanges", state.completedExchanges().stream().toList());
    cfg.set("used-breakables", state.usedBreakables().stream().toList());
    cfg.set("panel-solved", state.panelSolved());
    cfg.set("portal-unlocked", state.portalUnlocked());
    state.npcStages().forEach((npcId, stage) -> cfg.set("npc-stages." + npcId, stage));

    try {
      cfg.save(file);
    } catch (IOException e) {
      plugin.getLogger().warning("Could not save puzzle state for " + uuid + ": " + e.getMessage());
    }
  }

  /** Mutable per-player state. Not thread-safe — access only from the main thread. */
  public static class PlayerPuzzleState {
    private final Set<String> foundClues = new HashSet<>();
    private final Set<String> givenItems = new HashSet<>();
    private final Set<String> completedExchanges = new HashSet<>();
    private final Set<String> usedBreakables = new HashSet<>();
    private final Map<String, Integer> npcStages = new HashMap<>();
    private boolean panelSolved = false;
    private boolean portalUnlocked = false;

    public Set<String> foundClues() {
      return foundClues;
    }

    public Set<String> givenItems() {
      return givenItems;
    }

    public Set<String> completedExchanges() {
      return completedExchanges;
    }

    public Set<String> usedBreakables() {
      return usedBreakables;
    }

    public Map<String, Integer> npcStages() {
      return npcStages;
    }

    public boolean panelSolved() {
      return panelSolved;
    }

    public void setPanelSolved(boolean v) {
      panelSolved = v;
    }

    public boolean portalUnlocked() {
      return portalUnlocked;
    }

    public void setPortalUnlocked(boolean v) {
      portalUnlocked = v;
    }
  }
}

package com.storytimeproductions.eden.listeners;

import com.storytimeproductions.eden.Eden;
import com.storytimeproductions.eden.puzzle.ActivationPanel;
import org.bukkit.GameMode;
import org.bukkit.block.BlockFace;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

/** Routes right-clicks on the north face of pedestal blocks to {@link ActivationPanel}. */
public class PanelInteractListener implements Listener {

  private final Eden plugin;

  public PanelInteractListener(Eden plugin) {
    this.plugin = plugin;
  }

  @EventHandler
  public void onInteract(PlayerInteractEvent event) {
    if (event.getHand() != EquipmentSlot.HAND) return;
    if (event.getClickedBlock() == null) return;
    if (event.getBlockFace() != BlockFace.NORTH) return;
    if (event.getPlayer().getGameMode() != GameMode.ADVENTURE
        && event.getPlayer().getGameMode() != GameMode.SURVIVAL) return;

    boolean handled =
        plugin
            .getActivationPanel()
            .handleInteraction(
                event.getPlayer(), event.getClickedBlock().getLocation(), event.getBlockFace());

    if (handled) event.setCancelled(true);
  }
}

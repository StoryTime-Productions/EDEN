package com.storytimeproductions.eden.puzzle;

import com.mojang.datafixers.util.Pair;
import com.storytimeproductions.eden.Eden;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.world.entity.EquipmentSlot;
import org.bukkit.Material;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Forces a carved pumpkin onto the player's head for the duration of the puzzle. Removal is blocked
 * via event cancellation. The pumpkin is hidden from other players' entity view via Netty packet
 * interception of ClientboundSetEquipmentPacket.
 */
public class CinematicManager implements Listener {

  private static final String EQUIPMENT_MASK_KEY = "eden_equipment_mask";

  private static final UUID ST_EDEN_PACK_ID =
      UUID.fromString("ed3e0000-0000-0000-0000-000000000001");

  private final Eden plugin;
  private final Set<UUID> active = Collections.newSetFromMap(new ConcurrentHashMap<>());
  // Entity IDs of cinematic-active players — checked by every player's channel handler
  private final Set<Integer> activeCinematicEntityIds =
      Collections.newSetFromMap(new ConcurrentHashMap<>());

  public CinematicManager(Eden plugin) {
    this.plugin = plugin;
  }

  @EventHandler
  public void onPlayerJoin(PlayerJoinEvent event) {
    Player player = event.getPlayer();
    injectEquipmentMaskHandler(player);
    plugin
        .getServer()
        .getScheduler()
        .runTaskLater(
            plugin,
            () -> {
              if (!player.isOnline()) return;
              // Mask already-active cinematic players for the newcomer: the initial entity-spawn
              // equipment sync arrives before the pipeline handler catches it, so we push an
              // explicit EMPTY packet after chunks have loaded.
              for (UUID uid : active) {
                Player cinematic = plugin.getServer().getPlayer(uid);
                if (cinematic != null) {
                  sendFakeHeadEquipmentTo(
                      cinematic, net.minecraft.world.item.ItemStack.EMPTY, player);
                }
              }
              String lobbyWorld =
                  plugin
                      .getConfig()
                      .getString(
                          "settings.lobby-world",
                          plugin.getConfig().getString("portal-trigger.world", "lobby"));
              if (player.getWorld().getName().equals(lobbyWorld)
                  && !plugin.getPuzzleManager().isPortalUnlocked(player)) {
                applyCinematic(player);
              }
            },
            20L);
  }

  @EventHandler
  public void onPlayerQuit(PlayerQuitEvent event) {
    Player player = event.getPlayer();
    active.remove(player.getUniqueId());
    activeCinematicEntityIds.remove(player.getEntityId());
  }

  @EventHandler
  public void onInventoryClick(InventoryClickEvent event) {
    if (!(event.getWhoClicked() instanceof Player player)) return;
    if (!active.contains(player.getUniqueId())) return;
    if (event.getSlotType() == InventoryType.SlotType.ARMOR) {
      event.setCancelled(true);
    }
  }

  @EventHandler
  public void onPlayerDrop(PlayerDropItemEvent event) {
    if (!active.contains(event.getPlayer().getUniqueId())) return;
    if (event.getItemDrop().getItemStack().getType() == Material.CARVED_PUMPKIN) {
      event.setCancelled(true);
    }
  }

  public void applyCinematic(Player player) {
    active.add(player.getUniqueId());
    activeCinematicEntityIds.add(player.getEntityId());
    // Ensure all currently-online players have the masking handler
    for (Player p : plugin.getServer().getOnlinePlayers()) {
      injectEquipmentMaskHandler(p);
    }
    player.getInventory().setHelmet(new ItemStack(Material.CARVED_PUMPKIN));
    // Push a fake equipment packet so currently-online players immediately see no helmet
    sendFakeHeadEquipment(player, net.minecraft.world.item.ItemStack.EMPTY);
    sendStEdenPack(player);
  }

  /**
   * Removes the cinematic pumpkin. Call {@link #removeStEdenPack} separately to unload the pack.
   */
  public void removeCinematic(Player player) {
    active.remove(player.getUniqueId());
    activeCinematicEntityIds.remove(player.getEntityId());
    ItemStack helmet = player.getInventory().getHelmet();
    if (helmet != null && helmet.getType() == Material.CARVED_PUMPKIN) {
      player.getInventory().setHelmet(null);
    }
  }

  /** Sends a ClientboundSetEquipmentPacket directly to all other online players. */
  private void sendFakeHeadEquipment(Player wearer, net.minecraft.world.item.ItemStack headItem) {
    List<Pair<EquipmentSlot, net.minecraft.world.item.ItemStack>> slots = new ArrayList<>();
    slots.add(Pair.of(EquipmentSlot.HEAD, headItem));
    ClientboundSetEquipmentPacket pkt =
        new ClientboundSetEquipmentPacket(wearer.getEntityId(), slots);
    for (Player p : plugin.getServer().getOnlinePlayers()) {
      if (p.getUniqueId().equals(wearer.getUniqueId())) continue;
      ((CraftPlayer) p).getHandle().connection.send(pkt);
    }
  }

  /** Sends a fake head equipment packet for {@code wearer} to a single {@code recipient}. */
  private void sendFakeHeadEquipmentTo(
      Player wearer, net.minecraft.world.item.ItemStack headItem, Player recipient) {
    List<Pair<EquipmentSlot, net.minecraft.world.item.ItemStack>> slots = new ArrayList<>();
    slots.add(Pair.of(EquipmentSlot.HEAD, headItem));
    ClientboundSetEquipmentPacket pkt =
        new ClientboundSetEquipmentPacket(wearer.getEntityId(), slots);
    ((CraftPlayer) recipient).getHandle().connection.send(pkt);
  }

  private void sendStEdenPack(Player player) {
    try {
      String url = plugin.getConfig().getString("st-eden-pack.url");
      String hash = plugin.getConfig().getString("st-eden-pack.hash");
      if (url == null || hash == null) return;
      ClientboundResourcePackPushPacket pkt =
          new ClientboundResourcePackPushPacket(
              ST_EDEN_PACK_ID, url, hash, false, Optional.empty());
      ((CraftPlayer) player).getHandle().connection.send(pkt);
    } catch (Exception e) {
      plugin.getLogger().warning("Could not send ST-EDEN pack: " + e.getMessage());
    }
  }

  public void removeStEdenPack(Player player) {
    try {
      ClientboundResourcePackPopPacket pkt =
          new ClientboundResourcePackPopPacket(Optional.of(ST_EDEN_PACK_ID));
      ((CraftPlayer) player).getHandle().connection.send(pkt);
    } catch (Exception e) {
      plugin.getLogger().warning("Could not remove ST-EDEN pack: " + e.getMessage());
    }
  }

  /**
   * Injects a handler into the player's outbound Netty pipeline that masks the HEAD slot of any
   * ClientboundSetEquipmentPacket belonging to a cinematic-active entity.
   */
  private void injectEquipmentMaskHandler(Player player) {
    try {
      ChannelPipeline pipeline =
          ((CraftPlayer) player).getHandle().connection.connection.channel.pipeline();
      if (pipeline.get(EQUIPMENT_MASK_KEY) != null) return;
      final int selfEntityId = player.getEntityId();
      pipeline.addBefore(
          "packet_handler",
          EQUIPMENT_MASK_KEY,
          new ChannelDuplexHandler() {
            @Override
            public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise)
                throws Exception {
              if (msg instanceof ClientboundSetEquipmentPacket pkt
                  && pkt.getEntity() != selfEntityId
                  && activeCinematicEntityIds.contains(pkt.getEntity())) {
                List<Pair<EquipmentSlot, net.minecraft.world.item.ItemStack>> filtered =
                    new ArrayList<>();
                for (Pair<EquipmentSlot, net.minecraft.world.item.ItemStack> pair :
                    pkt.getSlots()) {
                  filtered.add(
                      pair.getFirst() == EquipmentSlot.HEAD
                          ? Pair.of(EquipmentSlot.HEAD, net.minecraft.world.item.ItemStack.EMPTY)
                          : pair);
                }
                msg = new ClientboundSetEquipmentPacket(pkt.getEntity(), filtered);
              }
              super.write(ctx, msg, promise);
            }
          });
    } catch (Exception e) {
      plugin.getLogger().warning("Could not inject equipment mask handler: " + e.getMessage());
    }
  }
}

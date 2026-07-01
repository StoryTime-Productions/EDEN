package com.storytimeproductions.eden.items;

import com.storytimeproductions.eden.Eden;
import edu.umd.cs.findbugs.annotations.Nullable;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/** Creates and identifies EDEN custom items using PDC tagging. */
public class ItemRegistry {

  private final NamespacedKey itemKey;

  public ItemRegistry(Eden plugin) {
    this.itemKey = new NamespacedKey(plugin, "eden_item");
  }

  /** Returns the EdenItem type of an ItemStack, or null if it is not an EDEN item. */
  public @Nullable EdenItem identify(ItemStack stack) {
    if (stack == null || !stack.hasItemMeta()) return null;
    String tag =
        stack.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    if (tag == null) return null;
    try {
      return EdenItem.valueOf(tag);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  /** Returns true if the player is holding an item of the given EdenItem type. */
  public boolean isHolding(org.bukkit.entity.Player player, EdenItem type) {
    return type == identify(player.getInventory().getItemInMainHand());
  }

  /** Creates an ItemStack for the given EdenItem. */
  public ItemStack create(EdenItem type) {
    return switch (type) {
      case EDEN_COMPASS -> buildCompass(type);
      case STORYTIME_ARCHIVE -> buildBook(type, "LeafyNemiBih", archivePages());
      default -> buildItem(type);
    };
  }

  @SuppressWarnings(
      "deprecation") // setDestroyableKeys replacement (ItemAdventurePredicate) is @Experimental in
  // Paper 26.1.2
  private ItemStack buildItem(EdenItem type) {
    ItemStack stack = new ItemStack(type.getMaterial());
    ItemMeta meta = stack.getItemMeta();
    meta.displayName(
        Component.text(type.getDisplayName())
            .color(NamedTextColor.WHITE)
            .decoration(TextDecoration.ITALIC, false));
    meta.lore(loreFor(type));
    meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, type.name());
    if (type == EdenItem.EDEN_SHOVEL) {
      // One use left before the shovel breaks.
      if (meta instanceof Damageable d) {
        d.setDamage(type.getMaterial().getMaxDurability() - 1);
      }
      // Adventure mode requires CanBreak to let the player initiate digging.
      meta.setDestroyableKeys(java.util.Set.of(org.bukkit.NamespacedKey.minecraft("gravel")));
    }
    if (type == EdenItem.EDEN_PICKAXE) {
      // 20 uses left — Minecraft reduces durability naturally when blocks are broken.
      if (meta instanceof Damageable d) {
        d.setDamage(type.getMaterial().getMaxDurability() - 20);
      }
      meta.setDestroyableKeys(java.util.Set.of(org.bukkit.NamespacedKey.minecraft("cobblestone")));
    }
    stack.setItemMeta(meta);
    return stack;
  }

  private ItemStack buildCompass(EdenItem type) {
    ItemStack stack = new ItemStack(Material.COMPASS);
    CompassMeta meta = (CompassMeta) stack.getItemMeta();
    meta.displayName(
        Component.text(type.getDisplayName())
            .color(NamedTextColor.WHITE)
            .decoration(TextDecoration.ITALIC, false));
    meta.lore(
        List.of(
            Component.text("Points toward what's next.")
                .color(NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, true)));
    meta.setLodestoneTracked(false);
    meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, type.name());
    stack.setItemMeta(meta);
    return stack;
  }

  private ItemStack buildBook(EdenItem type, String author, List<Component> pages) {
    ItemStack stack = new ItemStack(Material.WRITTEN_BOOK);
    BookMeta meta = (BookMeta) stack.getItemMeta();
    meta.setTitle(type.getDisplayName());
    meta.setAuthor(author);
    meta.pages(pages);
    meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, type.name());
    stack.setItemMeta(meta);
    return stack;
  }

  private List<Component> loreFor(EdenItem type) {
    return switch (type) {
      case VOSS_LEAF ->
          List.of(
              Component.text("\"The leaf is mine. Remember it.\"")
                  .color(NamedTextColor.GRAY)
                  .decoration(TextDecoration.ITALIC, true));
      case REYES_DOGTAG ->
          List.of(
              Component.text("REYES — 04")
                  .color(NamedTextColor.GRAY)
                  .decoration(TextDecoration.ITALIC, true));
      case REYES_FLAME ->
          List.of(
              Component.text("\"The flame is mine. Don't forget it.\"")
                  .color(NamedTextColor.GRAY)
                  .decoration(TextDecoration.ITALIC, true));
      case PARK_WAVE ->
          List.of(
              Component.text("\"Mine is the wave.\"")
                  .color(NamedTextColor.GRAY)
                  .decoration(TextDecoration.ITALIC, true));
      case EDEN_SCAFFOLDING ->
          List.of(
              Component.text("For the tower. From TheyCallMeSu.")
                  .color(NamedTextColor.GRAY)
                  .decoration(TextDecoration.ITALIC, true));
      case EDEN_SHOVEL ->
          List.of(
              Component.text("One dig left in it.")
                  .color(NamedTextColor.GRAY)
                  .decoration(TextDecoration.ITALIC, true));
      case EDEN_PICKAXE ->
          List.of(
              Component.text("Breaks cobblestone. About twenty swings.")
                  .color(NamedTextColor.GRAY)
                  .decoration(TextDecoration.ITALIC, true));
      default -> List.of();
    };
  }

  private List<Component> archivePages() {
    return List.of(
        Component.text(
            "STORYTIME ARCHIVE\nKept by LeafyNemiBih\n\nProject EDEN: a pre-war research team"
                + " operating under this settlement. Four members. They discovered a temporal"
                + " anomaly below the bunker."),
        Component.text(
            "EDEN MEMBERS:\n\nDr. Mara Voss — botanist. Buried herself in the graveyard. Left"
                + " something at the base of her own stone.\n\nCpl. Dante Reyes — security."
                + " Drove the evacuation truck. Left something inside it."),
        Component.text(
            "Lt. Hana Park — communications. Reached the top of the south border tower. Left a"
                + " signal board.\n\nDr. Samuel Orin — physicist. Designed the portal room."
                + " His lab is locked. He has the key to the order."),
        Component.text(
            "THE ACTIVATION SEQUENCE:\n\nThree symbols. One order. We found the symbols in"
                + " three locations.\n\nWe never found the order.\n\nOrin's journal has it."
                + "\n\nGet into his lab."));
  }
}

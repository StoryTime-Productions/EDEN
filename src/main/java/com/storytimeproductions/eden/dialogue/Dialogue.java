package com.storytimeproductions.eden.dialogue;

import edu.umd.cs.findbugs.annotations.Nullable;
import java.util.List;

/**
 * A stage of NPC dialogue — a sequence of lines, optional item grant, and optional item trigger.
 */
public record Dialogue(
    List<DialogueLine> lines,
    int lineDelayTicks,
    @Nullable String givesItem,
    @Nullable String requiresItem,
    boolean consumeRequired) {

  /** True if this dialogue stage requires the player to be holding a specific item. */
  public boolean hasItemRequirement() {
    return requiresItem != null && !requiresItem.isBlank();
  }
}

package com.storytimeproductions.eden.dialogue;

/** A single line of NPC dialogue with an optional delay before the next line is sent. */
public record DialogueLine(String text, int delayTicks) {

  public DialogueLine(String text) {
    this(text, 70);
  }
}

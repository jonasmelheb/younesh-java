package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThemeTest {
  private static Color awt(com.jediterm.core.Color c) {
    return new Color(c.getRed(), c.getGreen(), c.getBlue());
  }

  @Test
  void hexRoundTrip() {
    assertEquals(new Color(255, 0, 0), Theme.c("#ff0000"));
    assertEquals(new Color(0x12, 0xab, 0xef), Theme.c("#12ABEF"));
    assertEquals("#0102ff", Theme.hex(new Color(1, 2, 255)));
    assertEquals("#7c9cff", Theme.hex(Theme.c("#7c9cff")));
  }

  @Test
  void contrastFollowsWcag() {
    assertEquals(21.0, Theme.contrast(Color.BLACK, Color.WHITE), 1e-9);
    assertEquals(21.0, Theme.contrast(Color.WHITE, Color.BLACK), 1e-9);
    assertEquals(1.0, Theme.contrast(Color.GRAY, Color.GRAY), 1e-9);
  }

  @Test
  void mixIsLikeCssColorMix() {
    assertEquals(new Color(128, 128, 128), Theme.mix(Color.WHITE, Color.BLACK, 0.5f));
    assertEquals(Color.WHITE, Theme.mix(Color.WHITE, Color.BLACK, 1f));
    assertEquals(Color.BLACK, Theme.mix(Color.WHITE, Color.BLACK, 0f));
  }

  @Test
  void alphaKeepsTheColor() {
    Color c = Theme.alpha(new Color(10, 20, 30), 0.5f);
    assertEquals(List.of(10, 20, 30, 128), List.of(c.getRed(), c.getGreen(), c.getBlue(), c.getAlpha()));
  }

  @Test
  void readableKeepsAContrastingColor() {
    assertEquals(new Color(255, 255, 255), awt(Theme.readable(Color.WHITE, Color.BLACK)));
    Color fg = new Color(0x7c, 0x9c, 0xff);
    assertEquals(fg, awt(Theme.readable(fg, Theme.c("#0e0f13"))));
  }

  @Test
  void readableLightensPaleTextOnDarkBackground() {
    Color bg = Color.BLACK, fg = new Color(0x33, 0x33, 0x33);
    Color out = awt(Theme.readable(fg, bg));
    assertTrue(Theme.contrast(out, bg) >= 4.5);
    assertTrue(out.getRed() > fg.getRed());
  }

  @Test
  void readableDarkensPaleTextOnLightBackground() {
    Color bg = Color.WHITE, fg = new Color(0xcc, 0xcc, 0xcc);
    Color out = awt(Theme.readable(fg, bg));
    assertTrue(Theme.contrast(out, bg) >= 4.5);
    assertTrue(out.getRed() < fg.getRed());
  }

  @Test
  void themesAreRegisteredInOrder() {
    assertEquals(List.of("sombre", "minuit", "graphite", "clair"), List.copyOf(Theme.ALL.keySet()));
    for (Theme t : Theme.ALL.values()) assertEquals(16, t.ansi.length, t.id);
    assertFalse(Theme.of("clair").dark);
    assertTrue(Theme.of("minuit").dark);
    assertEquals(Theme.c("#0969da"), Theme.of("clair").link);
    assertEquals(Theme.c("#58a6ff"), Theme.of("sombre").link);
  }

  @Test
  void themeOverridesOnlyTheGivenAnsiColors() {
    Theme sombre = Theme.of("sombre"), minuit = Theme.of("minuit");
    assertEquals(Theme.c("#6ea8ff"), minuit.ansi[4]);
    assertEquals(sombre.ansi[1], minuit.ansi[1]);
  }

  @Test
  void unknownThemeFallsBackToSombre() {
    assertSame(Theme.ALL.get("sombre"), Theme.of("inconnu"));
    assertSame(Theme.ALL.get("sombre"), Theme.of(null));
  }
}

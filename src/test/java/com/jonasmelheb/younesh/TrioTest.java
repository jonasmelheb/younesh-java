package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Les trois boutons du haut de la barre latérale, sans écran : même largeur, logos seuls quand un nom ne tient plus.
class TrioTest {
  private static Ui.Trio trio(List<String> clicks) {
    Ui.Trio t = new Ui.Trio();
    t.add("✳", "Claude", Ui.Kind.PRIMARY, "Nouvelle discussion Claude Code (Ctrl+Maj+N)", () -> clicks.add("claude"));
    t.add("›_", "Terminal", Ui.Kind.NORMAL, "Terminal dans ton dossier personnel (Ctrl+Maj+Q)", () -> clicks.add("terminal"));
    t.add("⧉", "Sandbox", Ui.Kind.NORMAL, "Nouvelle sandbox sbx", () -> clicks.add("sandbox"));
    return t;
  }

  private static List<String> texts(Ui.Trio t) {
    List<String> out = new ArrayList<>();
    for (var c : t.getComponents()) out.add(((Ui.Btn) c).getText());
    return out;
  }

  @Test
  void compactWhenOneNameDoesNotFitItsShare() {
    // 3 parts de (236 - 2 × 4) / 3 = 76 px.
    assertFalse(Ui.Trio.compact(236, 3, new int[]{60, 76, 70}));
    assertTrue(Ui.Trio.compact(236, 3, new int[]{60, 77, 70}));
    assertFalse(Ui.Trio.compact(0, 0, new int[0]));
  }

  @Test
  void wideBarShowsNamesNarrowBarOnlyLogos() {
    Ui.Trio t = trio(new ArrayList<>());
    t.setSize(600, 30);
    t.doLayout();
    assertFalse(t.compact());
    assertEquals(List.of("✳ Claude", "›_ Terminal", "⧉ Sandbox"), texts(t));

    t.setSize(120, 30);
    t.doLayout();
    assertTrue(t.compact());
    assertEquals(List.of("✳", "›_", "⧉"), texts(t));

    t.setSize(600, 30);
    t.doLayout();
    assertEquals(List.of("✳ Claude", "›_ Terminal", "⧉ Sandbox"), texts(t));
  }

  @Test
  void sameWidthNameInTooltipAndAccessibleNameActionsWired() {
    List<String> clicks = new ArrayList<>();
    Ui.Trio t = trio(clicks);
    t.setSize(120, 30);
    t.doLayout();
    List<Integer> widths = new ArrayList<>();
    for (var c : t.getComponents()) {
      Ui.Btn b = (Ui.Btn) c;
      widths.add(b.getWidth());
      b.doClick(0);
    }
    assertEquals(1, widths.stream().distinct().count(), widths.toString());
    assertEquals(List.of("claude", "terminal", "sandbox"), clicks);
    Ui.Btn claude = (Ui.Btn) t.getComponent(0);
    assertEquals(Ui.Kind.PRIMARY, claude.kind);
    assertEquals("Claude", claude.getAccessibleContext().getAccessibleName());
    assertTrue(claude.getToolTipText().contains("Claude"));
    assertTrue(((Ui.Btn) t.getComponent(1)).getToolTipText().contains("Ctrl+Maj+Q"));
  }
}

package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;

import java.awt.Rectangle;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PanesTest {
  @Test
  void openAddsPanesUpToFour() {
    List<String> p = Panes.open(List.of(), "a", "b");
    assertEquals(List.of("a", "b"), p);
    p = Panes.open(p, "b", "c");
    assertEquals(List.of("a", "b", "c"), p);
    p = Panes.open(p, "c", "d");
    assertEquals(List.of("a", "b", "c", "d"), p);
  }

  @Test
  void openAtFourReplacesTheActivePane() {
    List<String> four = List.of("a", "b", "c", "d");
    assertEquals(List.of("a", "e", "c", "d"), Panes.open(four, "b", "e"));
    // Active inconnue : le dernier panneau est remplacé.
    assertEquals(List.of("a", "b", "c", "e"), Panes.open(four, null, "e"));
  }

  @Test
  void openNeverShowsADiscussionTwice() {
    assertEquals(List.of("a", "b"), Panes.open(List.of("a", "b"), "a", "b"));
    assertEquals(List.of(), Panes.open(List.of(), "a", "a"));
    assertEquals(List.of(), Panes.open(List.of(), null, "a"));
    assertEquals(List.of("a", "b", "c", "d"), Panes.open(List.of("a", "b", "c", "d"), "a", "c"));
  }

  @Test
  void sidebarClickReplacesTheActivePaneOnly() {
    assertEquals(List.of(), Panes.replace(List.of(), "a", "b"));
    assertEquals(List.of("a", "x", "c"), Panes.replace(List.of("a", "b", "c"), "b", "x"));
    assertEquals(List.of("a", "b", "c"), Panes.replace(List.of("a", "b", "c"), "b", "c"));
  }

  @Test
  void removeGoesFromFourToOne() {
    List<String> p = List.of("a", "b", "c", "d");
    p = Panes.remove(p, "d");
    assertEquals(List.of("a", "b", "c"), p);
    p = Panes.remove(p, "a");
    assertEquals(List.of("b", "c"), p);
    p = Panes.remove(p, "c");
    assertEquals(List.of(), p);
    assertEquals(List.of("a", "b"), Panes.remove(List.of("a", "b"), "zz"));
  }

  @Test
  void restoreDropsMissingDuplicatesAndExtras() {
    Set<String> known = Set.of("a", "b", "c", "d", "e");
    assertEquals(List.of("a", "c"), Panes.restore(List.of("a", "gone", "c"), known::contains));
    assertEquals(List.of("a", "b"), Panes.restore(List.of("a", "a", "b"), known::contains));
    assertEquals(List.of("a", "b", "c", "d"), Panes.restore(List.of("a", "b", "c", "d", "e"), known::contains));
    // Une seule discussion encore là : plein écran, comme avant.
    assertEquals(List.of(), Panes.restore(List.of("a", "gone"), known::contains));
    assertEquals(List.of(), Panes.restore(null, known::contains));
  }

  @Test
  void nextCyclesThroughPanes() {
    List<String> p = List.of("a", "b", "c");
    assertEquals("b", Panes.next(p, "a", 1));
    assertEquals("a", Panes.next(p, "c", 1));
    assertEquals("c", Panes.next(p, "a", -1));
    assertEquals("a", Panes.next(p, "zz", 1));
    assertNull(Panes.next(List.of(), "a", 1));
  }

  @Test
  void layoutPlacesOneToFourPanes() {
    Panes.Layout one = Panes.layout(1, 1000, 600, 0.5, 0.5, 6);
    assertEquals(new Rectangle(0, 0, 1000, 600), one.panes()[0]);
    assertNull(one.vertical());

    Panes.Layout two = Panes.layout(2, 1006, 600, 0.5, 0.5, 6);
    assertEquals(new Rectangle(0, 0, 500, 600), two.panes()[0]);
    assertEquals(new Rectangle(506, 0, 500, 600), two.panes()[1]);
    assertEquals(new Rectangle(500, 0, 6, 600), two.vertical());
    assertNull(two.horizontal());

    Panes.Layout three = Panes.layout(3, 1006, 606, 0.5, 0.5, 6);
    assertEquals(new Rectangle(0, 0, 500, 606), three.panes()[0]);
    assertEquals(new Rectangle(506, 0, 500, 300), three.panes()[1]);
    assertEquals(new Rectangle(506, 306, 500, 300), three.panes()[2]);
    assertEquals(new Rectangle(506, 300, 500, 6), three.horizontal());

    Panes.Layout four = Panes.layout(4, 1006, 606, 0.5, 0.5, 6);
    assertEquals(new Rectangle(0, 0, 500, 300), four.panes()[0]);
    assertEquals(new Rectangle(506, 306, 500, 300), four.panes()[2]);
    assertEquals(new Rectangle(0, 306, 500, 300), four.panes()[3]);
    // Avec 4 panneaux, un seul séparateur horizontal pour les deux colonnes.
    assertEquals(new Rectangle(0, 300, 1006, 6), four.horizontal());
  }

  @Test
  void layoutKeepsDividersWithinBounds() {
    Panes.Layout far = Panes.layout(2, 1000, 600, 0.99, 0.5, 6);
    assertTrue(far.panes()[1].width >= 190);
    assertEquals(0.2, Panes.clamp(0.01));
    assertEquals(0.5, Panes.clamp(Double.NaN));
  }
}

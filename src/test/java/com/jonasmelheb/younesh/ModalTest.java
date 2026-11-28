package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;

import java.awt.Rectangle;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Les fenêtres trop hautes : bornées à l'écran utile, titre et boutons jamais hors de l'écran (sans écran).
class ModalTest {
  // 1920×1200 à 125 % : 1536×960 px logiques, moins la barre des tâches.
  private static final Rectangle PC = new Rectangle(0, 0, 1536, 912);

  @Test
  void heightIsBoundedToTheWorkAreaMinusMargins() {
    assertEquals(664, Ui.Modal.fitHeight(664, 912));   // les Réglages tiennent : rien ne change
    assertEquals(880, Ui.Modal.fitHeight(1000, 912));
    assertEquals(880, Ui.Modal.fitHeight(880, 912));
    assertEquals(1, Ui.Modal.fitHeight(500, 0));
  }

  @Test
  void topIsBroughtBackIntoTheWorkArea() {
    assertEquals(300, Ui.Modal.fitY(300, 400, PC));
    assertEquals(16, Ui.Modal.fitY(-50, 400, PC));         // le titre ne sort pas par le haut
    assertEquals(912 - 16 - 880, Ui.Modal.fitY(200, 880, PC)); // ni les boutons par le bas
    // Second écran au-dessus du premier.
    Rectangle top = new Rectangle(0, -1080, 1920, 1040);
    assertEquals(-1080 + 16, Ui.Modal.fitY(-1200, 300, top));
    assertEquals(-40 - 16 - 300, Ui.Modal.fitY(0, 300, top));
  }
}

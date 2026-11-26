package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Seules les fonctions statiques sont appelées : aucune fenêtre n'est créée.
class YouneshTest {
  @Test
  void apiBillingRecognizesApiHeaders() {
    assertTrue(Younesh.apiBilling("Opus 5 with medium effort · Claude API"));
    assertTrue(Younesh.apiBilling("API Usage Billing"));
    assertTrue(Younesh.apiBilling("Opus 5 ·\u001b[1C Claude API\u001b[0m"));
  }

  @Test
  void apiBillingIgnoresSubscriptions() {
    assertFalse(Younesh.apiBilling("Opus 5 with medium effort · Claude Max"));
    assertFalse(Younesh.apiBilling("Opus 5 · Claude Pro"));
    assertFalse(Younesh.apiBilling("· Claude API-key docs"));
    assertFalse(Younesh.apiBilling("Claude API"));
  }

  @Test
  void claudeTitleTakesTheNameAfterTheSymbol() {
    assertEquals("Mon projet", Younesh.claudeTitle("✳ Mon projet"));
    assertEquals("Nom", Younesh.claudeTitle("  ⠂  Nom  "));
  }

  @Test
  void claudeTitleIgnoresShellTitlesAndTheDefault() {
    assertNull(Younesh.claudeTitle("✳ Claude Code"));
    assertNull(Younesh.claudeTitle("C:\\Users\\moi"));
    assertNull(Younesh.claudeTitle("bash"));
    assertNull(Younesh.claudeTitle("✳"));
    assertNull(Younesh.claudeTitle(""));
  }

  @Test
  void basenameOfWindowsAndPosixPaths() {
    assertEquals("b", Younesh.basename("C:\\a\\b"));
    assertEquals("b", Younesh.basename("C:\\a\\b\\"));
    assertEquals("y", Younesh.basename("/x/y/"));
    assertEquals("C:", Younesh.basename("C:\\"));
    assertEquals("", Younesh.basename(null));
    assertEquals("", Younesh.basename("  "));
  }
}

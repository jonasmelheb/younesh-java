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
  void pageKeysSwitchPanesOnlyWithShiftAndSeveralPanes() {
    assertTrue(Younesh.pageStep(true, 2));
    assertTrue(Younesh.pageStep(true, 4));
    // Sans panneau, ou sans Maj : discussion suivante / précédente, comme avant.
    assertFalse(Younesh.pageStep(true, 0));
    assertFalse(Younesh.pageStep(false, 3));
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

  @Test
  void keepsBufferSkipsHelperTabs() {
    Store.Session shell = new Store.Session();
    Store.Session helper = new Store.Session();
    helper.helper = "Préparation du poste (sbx)";
    Store.Session claude = new Store.Session();
    claude.kind = "claude";
    assertTrue(Younesh.keepsBuffer(shell));
    assertFalse(Younesh.keepsBuffer(helper));
    assertFalse(Younesh.keepsBuffer(claude));
    assertFalse(Younesh.keepsBuffer(null));
  }

  @Test
  void dropUnkeptForgetsHelperBuffersEvenFromAnOlderVersion() {
    Store store = new Store();
    Store.Session shell = new Store.Session();
    Store.Session helper = new Store.Session();
    helper.helper = "Préparation du poste (sbx)";
    Store.Session closedHelper = new Store.Session();
    closedHelper.helper = "Installation · demo";
    Store.Session closedShell = new Store.Session();
    store.sessions.add(shell);
    store.sessions.add(helper);
    store.closed.add(closedHelper);
    store.closed.add(closedShell);
    java.util.Map<String, String> buffers = new java.util.HashMap<>(java.util.Map.of(
      shell.id, "ls", helper.id, "sbx secret … --value jeton-en-clair", closedHelper.id, "jeton-en-clair",
      closedShell.id, "pwd", "disparue", "vieux"));
    Younesh.dropUnkept(buffers, store);
    assertEquals(java.util.Map.of(shell.id, "ls", closedShell.id, "pwd"), buffers);
  }

  // Une commande qui attend des secrets n'est jamais tapée dans un shell lancé sans eux (variables vides).
  @Test
  void secretPrefillIsDroppedWithoutItsSecrets() {
    Store.Session s = new Store.Session();
    s.prefill = new Store.Prefill("sbx login --token $env:T", true);
    s.prefill.secret = true;
    assertFalse(Younesh.dropSecretPrefill(s, true));
    assertTrue(s.prefill != null);
    assertTrue(Younesh.dropSecretPrefill(s, false));
    assertNull(s.prefill);

    s.prefill = new Store.Prefill("sbx version", true);
    assertFalse(Younesh.dropSecretPrefill(s, false));
    assertEquals("sbx version", s.prefill.text);
  }
}

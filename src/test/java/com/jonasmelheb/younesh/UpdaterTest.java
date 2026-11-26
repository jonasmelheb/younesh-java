package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdaterTest {
  @Test
  void newerComparesEachPart() {
    assertTrue(Updater.newer("0.5.7", "0.5.6"));
    assertTrue(Updater.newer("0.6.0", "0.5.9"));
    assertTrue(Updater.newer("1.0.0", "0.99.99"));
    assertFalse(Updater.newer("0.5.5", "0.5.6"));
    assertFalse(Updater.newer("0.4.9", "0.5.0"));
  }

  @Test
  void sameVersionIsNotNewer() {
    assertFalse(Updater.newer("0.5.6", "0.5.6"));
  }

  @Test
  void partsAreComparedAsNumbersNotText() {
    assertTrue(Updater.newer("0.10.0", "0.9.0"));
    assertFalse(Updater.newer("0.9.0", "0.10.0"));
  }

  @Test
  void missingPartsCountAsZero() {
    assertFalse(Updater.newer("1.0", "1.0.0"));
    assertFalse(Updater.newer("1.0.0", "1"));
    assertTrue(Updater.newer("1.0.1", "1.0"));
    assertTrue(Updater.newer("1.0", "0.9.9"));
  }

  @Test
  void onlyTheFirstThreePartsCount() {
    assertFalse(Updater.newer("1.0.0.5", "1.0.0"));
  }

  @Test
  void nonNumericPartsCountAsZero() {
    assertFalse(Updater.newer("1.x.0", "1.0.0"));
    assertTrue(Updater.newer("1.0.0", "x.y.z"));
  }
}

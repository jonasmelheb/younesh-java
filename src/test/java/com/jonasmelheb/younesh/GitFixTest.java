package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Seuls les cas qui ne lisent pas la liste des processus sont testés : aucun git du PC n'est touché.
class GitFixTest {
  private static final Instant LOCKED = Instant.parse("2026-01-01T12:00:00Z");

  @TempDir
  Path dir;

  @Test
  void isGitMatchesOnlyGitExe() {
    assertTrue(GitFix.isGit("C:\\Program Files\\Git\\cmd\\git.exe"));
    assertTrue(GitFix.isGit("C:\\Program Files\\Git\\mingw64\\bin\\GIT.EXE"));
    assertTrue(GitFix.isGit("git.exe"));
    assertFalse(GitFix.isGit("C:\\Program Files\\Git\\cmd\\gitk.exe"));
    assertFalse(GitFix.isGit("C:\\tools\\legit.exe"));
    assertFalse(GitFix.isGit("C:\\Program Files\\Git\\bin\\bash.exe"));
  }

  @Test
  void lockWindowIsFrom30SecondsBeforeTo5SecondsAfter() {
    assertTrue(GitFix.inLockWindow(LOCKED, LOCKED));
    assertTrue(GitFix.inLockWindow(LOCKED.minusSeconds(30), LOCKED));
    assertFalse(GitFix.inLockWindow(LOCKED.minusSeconds(30).minusMillis(1), LOCKED));
    assertTrue(GitFix.inLockWindow(LOCKED.plusSeconds(5), LOCKED));
    assertFalse(GitFix.inLockWindow(LOCKED.plusSeconds(5).plusMillis(1), LOCKED));
  }

  @Test
  void holdsLockNeedsAlmostNoCpuAndAStartInTheWindow() {
    assertTrue(GitFix.holdsLock(Duration.ofMillis(19), LOCKED.minusSeconds(1), LOCKED));
    assertFalse(GitFix.holdsLock(Duration.ofMillis(20), LOCKED.minusSeconds(1), LOCKED));
    assertFalse(GitFix.holdsLock(Duration.ZERO, LOCKED.minusSeconds(60), LOCKED));
    assertFalse(GitFix.holdsLock(null, LOCKED, LOCKED));
    assertFalse(GitFix.holdsLock(Duration.ZERO, null, LOCKED));
  }

  @Test
  void releaseLockKeepsTheLockWhenNoGitWasKilled() throws IOException {
    Path lock = Files.writeString(dir.resolve("config.lock"), "");
    Instant locked = Files.getLastModifiedTime(lock).toInstant();
    assertFalse(GitFix.releaseLock(lock, locked, List.of(), () -> false));
    assertTrue(Files.exists(lock));
  }

  @Test
  void unlockIgnoresAMissingLock() {
    assertEquals(0, GitFix.unlock(dir.resolve("config.lock")));
    assertEquals(0, GitFix.cleanLocks(List.of(dir.toString())));
  }

  @Test
  void unlockLeavesARecentLockAlone() throws IOException {
    Path lock = Files.createDirectories(dir.resolve(".git")).resolve("config.lock");
    Files.writeString(lock, "");
    assertEquals(0, GitFix.cleanLocks(List.of(dir.toString())));
    assertTrue(Files.exists(lock));
  }
}

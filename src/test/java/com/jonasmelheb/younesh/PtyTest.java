package com.jonasmelheb.younesh;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class PtyTest {
  @TempDir
  Path dir;

  @Test
  void cleanEnvRemovesClaudeMarkersAndItsColorSettings() {
    Map<String, String> env = Pty.cleanEnv(Map.of(
      "CLAUDECODE", "1", "CLAUDE_CODE_SESSION_ID", "x", "NO_COLOR", "1", "FORCE_COLOR", "0",
      "CLAUDE_CODE_GIT_BASH_PATH", "C:\\Git\\bin\\bash.exe", "HOME", "/home/moi"));
    assertEquals(Map.of("CLAUDE_CODE_GIT_BASH_PATH", "C:\\Git\\bin\\bash.exe", "HOME", "/home/moi"), env);
  }

  @Test
  void cleanEnvKeepsTheUserColorSettingsOutsideClaude() {
    Map<String, String> parent = Map.of("NO_COLOR", "1", "CLAUDE_PID", "42");
    assertEquals(Map.of("NO_COLOR", "1"), Pty.cleanEnv(parent));
    assertEquals(2, parent.size());
  }

  // Un Younesh lancé depuis un terminal de Younesh n'hérite pas du fichier d'id ni du hook de ce terminal.
  @Test
  void cleanEnvRemovesTheVariablesYouneshGivesItsTerminals() {
    Map<String, String> env = Pty.cleanEnv(Map.of(
      "YOUNESH_ID_FILE", "/x/claude-ids/1", "YOUNESH_CLAUDE_SETTINGS", "/x/claude-hook.json",
      "YOUNESH_ZDOTDIR", "/x/shell/zsh", "YOUNESH_USER_ZDOTDIR", "/home/moi/.config/zsh",
      "ZDOTDIR", "/home/moi/.config/zsh", "YOUNESH_PTY_LOG", "1"));
    assertEquals(Map.of("ZDOTDIR", "/home/moi/.config/zsh", "YOUNESH_PTY_LOG", "1"), env);
  }

  @Test
  void getIgnoresCase() {
    Map<String, String> env = Map.of("PATH", "/bin");
    assertEquals("/bin", Pty.get(env, "Path"));
    assertNull(Pty.get(env, "HOME"));
  }

  @Test
  void mergeExpandsVariablesAndJoinsSystemAndUserPaths() {
    Map<String, String> env = new HashMap<>(Map.of("PATH", "ancien", "USERPROFILE", "C:\\Users\\moi"));
    Pty.merge(env, JsonParser.parseString("""
      [
        {"s": 0, "n": "Path", "v": "C:\\\\Windows"},
        {"s": 0, "n": "TEMP", "v": "%USERPROFILE%\\\\Temp"},
        {"s": 1, "n": "Path", "v": "ignoré"},
        {"s": 2, "n": "Path", "v": "%USERPROFILE%\\\\bin"},
        {"s": 2, "n": "AUTRE", "v": "%INCONNUE%"}
      ]""").getAsJsonArray());
    assertEquals("C:\\Windows;C:\\Users\\moi\\bin", env.get("Path"));
    assertFalse(env.containsKey("PATH"));
    assertEquals("C:\\Users\\moi\\Temp", env.get("TEMP"));
    assertEquals("%INCONNUE%", env.get("AUTRE"));
  }

  @Test
  void mergeUsesTheUserPathAloneWithoutASystemOne() {
    Map<String, String> env = new HashMap<>();
    Pty.merge(env, JsonParser.parseString("[{\"s\": 2, \"n\": \"PATH\", \"v\": \"C:\\\\bin\"}]").getAsJsonArray());
    assertEquals(Map.of("Path", "C:\\bin"), env);
  }

  @Test
  void whichFindsTheProgramInThePath() throws IOException {
    Path empty = Files.createDirectories(dir.resolve("vide"));
    Path bin = Files.createDirectories(dir.resolve("bin"));
    Path exe = Files.writeString(bin.resolve(Shells.WIN ? "outil.exe" : "outil"), "");
    Map<String, String> env = Map.of("PATH", empty + File.pathSeparator + bin);
    assertEquals(exe.toString(), Pty.which(env, "outil"));
  }

  @Test
  void whichFallsBackToTheBareName() {
    assertEquals("introuvable", Pty.which(Map.of("PATH", dir.toString()), "introuvable"));
    assertEquals("introuvable", Pty.which(Map.of(), "introuvable"));
  }
}

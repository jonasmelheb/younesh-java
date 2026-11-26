package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ShellsTest {
  private static final Shells.Shell BASH = new Shells.Shell("bash", "bash", "/bin/bash", List.of("-l"), "posix");
  private static final Shells.Shell GITBASH = new Shells.Shell("gitbash", "Git Bash", "C:\\Git\\bin\\bash.exe", List.of("--login", "-i"), "posix");
  private static final Shells.Shell PWSH = new Shells.Shell("pwsh", "PowerShell 7", "pwsh.exe", List.of("-NoLogo"), "powershell");
  private static final Shells.Shell CMD = new Shells.Shell("cmd", "Invite de commandes", "cmd.exe", List.of(), "cmd");
  private static final Shells.Shell WSL = new Shells.Shell("wsl", "WSL", "wsl.exe", List.of(), "posix");

  @TempDir
  Path dir;

  private static Store.Session claude(boolean started, String args) {
    Store.Session s = new Store.Session();
    s.kind = "claude";
    s.claudeId = "abc";
    s.claudeStarted = started;
    s.claudeArgs = args;
    return s;
  }

  // ---------- commande de démarrage ----------

  @Test
  void startupCommandStartsANewClaudeSession() {
    assertEquals("claude --session-id abc", Shells.startupCommand(claude(false, null), BASH));
    assertEquals("claude --session-id abc --model x", Shells.startupCommand(claude(false, "  --model x "), BASH));
  }

  @Test
  void startupCommandResumesAStartedClaudeSession() {
    assertEquals("claude --resume abc --model x || claude --session-id abc --model x", Shells.startupCommand(claude(true, "--model x"), BASH));
    assertEquals("claude --resume abc; if (-not $?) { claude --session-id abc }", Shells.startupCommand(claude(true, " "), PWSH));
  }

  @Test
  void startupCommandOfAShellIsItsTrimmedCommand() {
    Store.Session s = new Store.Session();
    s.command = "  npm run dev ";
    assertEquals("npm run dev", Shells.startupCommand(s, BASH));
    s.command = "  ";
    assertNull(Shells.startupCommand(s, BASH));
    s.command = null;
    assertNull(Shells.startupCommand(s, BASH));
  }

  // ---------- ligne de commande ----------

  @Test
  void commandLineWithoutCommandIsTheShellItself() {
    assertEquals(List.of("/bin/bash", "-l"), Shells.commandLine(BASH, null));
    assertEquals(List.of("cmd.exe"), Shells.commandLine(CMD, null));
  }

  @Test
  void commandLineForEachFamily() {
    assertEquals(List.of("pwsh.exe", "-NoLogo", "-NoExit", "-Command", "claude"), Shells.commandLine(PWSH, "claude"));
    assertEquals(List.of("cmd.exe", "/K", "claude"), Shells.commandLine(CMD, "claude"));
    assertEquals(List.of("wsl.exe", "-e", "bash", "-lic", "claude; exec bash -li"), Shells.commandLine(WSL, "claude"));
    assertEquals(List.of("/bin/bash", "-l", "-i", "-c", "claude; exec '/bin/bash' -l"), Shells.commandLine(BASH, "claude"));
    assertEquals(List.of("C:\\Git\\bin\\bash.exe", "--login", "-i", "-i", "-c", "claude; exec 'C:\\Git\\bin\\bash.exe' --login -i"),
      Shells.commandLine(GITBASH, "claude"));
  }

  @Test
  void announcingLineAddsThePromptHookForPowerShellOnly() {
    List<String> ps = Shells.announcingLine(PWSH);
    assertEquals(List.of("pwsh.exe", "-NoLogo", "-NoExit", "-Command"), ps.subList(0, 4));
    assertEquals(5, ps.size());
    assertEquals(List.of("/bin/bash", "-l"), Shells.announcingLine(BASH));
    assertEquals(List.of("cmd.exe"), Shells.announcingLine(CMD));
  }

  @Test
  void announcingEnvForCmdAndGitBash() {
    assertEquals(Map.of("PROMPT", "$e]9;9;$P$e\\$P$G"), Shells.announcingEnv(CMD));
    assertEquals(List.of("PROMPT_COMMAND"), List.copyOf(Shells.announcingEnv(GITBASH).keySet()));
    assertEquals(Map.of(), Shells.announcingEnv(BASH));
    assertEquals(Map.of(), Shells.announcingEnv(PWSH));
  }

  // ---------- branche git ----------

  @Test
  void gitBranchReadsHead() throws IOException {
    Files.createDirectories(dir.resolve(".git"));
    Files.writeString(dir.resolve(".git/HEAD"), "ref: refs/heads/feature/x\n");
    assertEquals("feature/x", Shells.gitBranch(dir.toString()));
  }

  @Test
  void gitBranchLooksInParentFolders() throws IOException {
    Files.createDirectories(dir.resolve(".git"));
    Files.writeString(dir.resolve(".git/HEAD"), "ref: refs/heads/main\n");
    Path sub = Files.createDirectories(dir.resolve("a/b"));
    assertEquals("main", Shells.gitBranch(sub.toString()));
  }

  @Test
  void gitBranchShowsAShortHashWhenDetached() throws IOException {
    Files.createDirectories(dir.resolve(".git"));
    Files.writeString(dir.resolve(".git/HEAD"), "0123456789abcdef0123456789abcdef01234567\n");
    assertEquals("0123456", Shells.gitBranch(dir.toString()));
  }

  @Test
  void gitBranchFollowsAGitFile() throws IOException {
    Path gitDir = Files.createDirectories(dir.resolve("main/.git/worktrees/w"));
    Files.writeString(gitDir.resolve("HEAD"), "ref: refs/heads/wt\n");
    Path wt = Files.createDirectories(dir.resolve("wt"));
    Files.writeString(wt.resolve(".git"), "gitdir: ../main/.git/worktrees/w\n");
    assertEquals("wt", Shells.gitBranch(wt.toString()));
  }

  @Test
  void gitBranchWithoutFolder() {
    assertNull(Shells.gitBranch(null));
    assertNull(Shells.gitBranch(""));
  }
}

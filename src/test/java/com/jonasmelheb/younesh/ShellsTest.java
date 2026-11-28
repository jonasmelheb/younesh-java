package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    // Entre les parenthèses de Write, la virgule sépare ses arguments : -f doit être dans ses propres parenthèses.
    assertTrue(ps.get(4).contains("[Console]::Write(('{0}]9;9;{1}{0}\\' -f [char]27,$PWD.ProviderPath))"));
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

  // ---------- reprise de Claude avec le hook ----------

  private static final String A = "11111111-2222-3333-4444-555555555555";
  // Le dossier de données d'un utilisateur au nom composé : espace, apostrophe et accent.
  private static final String WIN_HOOK = "C:\\Users\\Zoé O'Brien\\AppData\\Roaming\\younesh-java\\claude-hook.json";
  private static final String MAC_HOOK = "/Users/zoé o'brien/.younesh-java/claude-hook.json";
  private static final Shells.Shell ZSH = new Shells.Shell("zsh", "zsh", "/bin/zsh", List.of("-l"), "posix");
  private static final Shells.Shell FISH = new Shells.Shell("fish", "fish", "/opt/homebrew/bin/fish", List.of("-l"), "posix");

  private static Store.Session claudeWithId(String args) {
    Store.Session s = claude(true, args);
    s.claudeId = A;
    return s;
  }

  @Test
  void quoteFollowsEachShell() {
    assertEquals("'C:\\Users\\Zoé O''Brien\\x.json'", Shells.quote(PWSH, "C:\\Users\\Zoé O'Brien\\x.json"));
    assertEquals("'C:\\Users\\O\u2019\u2019Brien'", Shells.quote(PWSH, "C:\\Users\\O\u2019Brien"));
    assertEquals("\"C:\\Users\\Zoé O'Brien\\x.json\"", Shells.quote(CMD, "C:\\Users\\Zoé O'Brien\\x.json"));
    assertEquals("'/Users/zoé o'\\''brien/x.json'", Shells.quote(ZSH, "/Users/zoé o'brien/x.json"));
  }

  @Test
  void claudeWithATranscriptIsResumedWithTheHook() {
    String q = Shells.quote(ZSH, MAC_HOOK);
    assertEquals("claude --settings " + q + " --resume " + A + " --model x || claude --settings " + q + " --session-id " + A + " --model x",
      Shells.startupCommand(claudeWithId("--model x"), ZSH, new Shells.Claude(MAC_HOOK, A, true)));
    String p = Shells.quote(PWSH, WIN_HOOK);
    assertEquals("claude --settings " + p + " --resume " + A + "; if ($LASTEXITCODE -ne 0) { claude --settings " + p + " --session-id " + A + " }",
      Shells.startupCommand(claudeWithId(null), PWSH, new Shells.Claude(WIN_HOOK, A, true)));
    String c = Shells.quote(CMD, WIN_HOOK);
    assertEquals("claude --settings " + c + " --resume " + A + " || claude --settings " + c + " --session-id " + A,
      Shells.startupCommand(claudeWithId(null), CMD, new Shells.Claude(WIN_HOOK, A, true)));
  }

  // Plus de --resume voué à l'échec (« No conversation found »), même si la discussion avait déjà démarré.
  @Test
  void claudeWithoutTranscriptStartsWithItsId() {
    assertEquals("claude --settings " + Shells.quote(PWSH, WIN_HOOK) + " --session-id " + A,
      Shells.startupCommand(claudeWithId(" "), PWSH, new Shells.Claude(WIN_HOOK, A, false)));
  }

  @Test
  void shellResumesClaudeOnlyIfItWasRunningAndItsConversationExists() {
    Store.Session s = new Store.Session();
    s.command = "npm run dev";
    Shells.Claude found = new Shells.Claude(WIN_HOOK, A, true);
    assertEquals("npm run dev", Shells.startupCommand(s, PWSH, found));
    s.claudeLive = true;
    assertTrue(Shells.resumesInShell(s, found));
    assertEquals("claude --settings " + Shells.quote(PWSH, WIN_HOOK) + " --resume " + A, Shells.startupCommand(s, PWSH, found));
    assertEquals("npm run dev", Shells.startupCommand(s, PWSH, new Shells.Claude(WIN_HOOK, A, false)));
    assertEquals("npm run dev", Shells.startupCommand(s, PWSH, new Shells.Claude(WIN_HOOK, null, false)));
    assertEquals("npm run dev", Shells.startupCommand(s, WSL, new Shells.Claude(null, A, true)));
    s.command = null;
    assertNull(Shells.startupCommand(s, PWSH, new Shells.Claude(WIN_HOOK, null, false)));
    assertFalse(Shells.resumesInShell(claudeWithId(null), found));
  }

  @Test
  void powershellGetsTheClaudeFunctionBeforeTheStartupCommand() {
    Path data = Path.of("données");
    assertEquals(List.of("pwsh.exe", "-NoLogo", "-NoExit", "-Command", Shells.PS_CLAUDE), Shells.line(PWSH, null, false, data));
    List<String> line = Shells.line(PWSH, "claude --resume x", true, data);
    assertEquals(5, line.size());
    assertTrue(line.get(4).startsWith(Shells.PS_CLAUDE + "; $global:__younesh_prompt"));
    assertTrue(line.get(4).endsWith("; claude --resume x"));
  }

  // Une entrée pipée passe à claude ; sans entrée pipée, $input n'est jamais utilisé (claude garde son terminal).
  @Test
  void powershellFunctionForwardsPipedInputOnlyWhenThereIsSome() {
    String f = Shells.PS_CLAUDE;
    assertEquals(2, f.split("if \\(\\$MyInvocation\\.ExpectingInput\\)", -1).length - 1);
    assertEquals(2, f.split("\\$input", -1).length - 1);   // les deux seulement dans la branche pipée
    assertTrue(f.contains("{ $input | & $c.Source @args } else { & $c.Source @args }"));
    assertTrue(f.contains("{ $input | & $c.Source --settings $env:YOUNESH_CLAUDE_SETTINGS @args } else { & $c.Source --settings $env:YOUNESH_CLAUDE_SETTINGS @args }"));
    assertFalse(f.contains("\""));
    // Accolades équilibrées : la définition reste une seule commande dans -Command.
    assertEquals(f.chars().filter(ch -> ch == '{').count(), f.chars().filter(ch -> ch == '}').count());
  }

  // pty4j entoure de " un argument qui contient un espace, sans échapper ceux qu'il contient : -Command n'en a aucun.
  @Test
  void powershellCommandSurvivesTheWindowsCommandLine() {
    Store.Session s = claudeWithId("--model x");
    String cmd = Shells.startupCommand(s, PWSH, new Shells.Claude(WIN_HOOK, A, true));
    List<String> line = Shells.line(PWSH, cmd, true, Path.of("données"));
    assertFalse(line.get(4).contains("\""), line.get(4));
    String joined = com.pty4j.windows.winpty.WinPtyProcess.joinCmdArgs(line.toArray(String[]::new));
    assertTrue(joined.endsWith(" -Command \"" + line.get(4) + "\""), joined);
  }

  @Test
  void cmdGetsADoskeyMacro() {
    Path data = Path.of("données");
    assertEquals(List.of("cmd.exe", "/K", Shells.CMD_CLAUDE), Shells.line(CMD, null, true, data));
    assertEquals(List.of("cmd.exe", "/K", Shells.CMD_CLAUDE + " & claude --resume x"), Shells.line(CMD, "claude --resume x", false, data));
    assertTrue(Shells.CMD_CLAUDE.startsWith("doskey claude=claude --settings \"%YOUNESH_CLAUDE_SETTINGS%\" $*"));
  }

  @Test
  void zshKeepsItsArgumentsAndRelaunchesWithYouneshZdotdir(@TempDir Path data) {
    Reprise.install(data);
    assertEquals(List.of("/bin/zsh", "-l"), Shells.line(ZSH, null, true, data));
    String zdot = Shells.posixQuote(Reprise.zshDir(data).toString());
    assertEquals(List.of("/bin/zsh", "-l", "-i", "-c", "claude; export ZDOTDIR=" + zdot + "; exec '/bin/zsh' -l"), Shells.line(ZSH, "claude", false, data));
  }

  @Test
  void bashReadsYouneshRcfileInsteadOfLogin(@TempDir Path data) {
    Reprise.install(data);
    String rc = Reprise.bashrc(data, true).toString();
    assertEquals(List.of("/bin/bash", "--rcfile", rc, "-i"), Shells.line(BASH, null, true, data));
    assertEquals(List.of("/bin/bash", "--rcfile", rc, "-i", "-i", "-c", "claude; exec '/bin/bash' --rcfile " + Shells.posixQuote(rc) + " -i"),
      Shells.line(BASH, "claude", false, data));
    Shells.Shell plain = new Shells.Shell("bash", "bash", "/usr/bin/bash", List.of(), "posix");
    assertEquals(List.of("/usr/bin/bash", "--rcfile", Reprise.bashrc(data, false).toString(), "-i"), Shells.line(plain, null, false, data));
  }

  @Test
  void gitBashGetsAMsysPathForTheRcfile(@TempDir Path base) {
    Path data = base.resolve("données d'essai");
    Reprise.install(data);
    String rc = Reprise.bashrc(data, true).toString().replace('\\', '/');
    assertEquals(List.of("C:\\Git\\bin\\bash.exe", "--rcfile", "\"" + rc + "\"", "-i"), Shells.line(GITBASH, null, true, data));
    // Gardé tel quel par pty4j, entre " : MSYS ne prend pas l'apostrophe pour un guillemet.
    String joined = com.pty4j.windows.winpty.WinPtyProcess.joinCmdArgs(Shells.line(GITBASH, null, true, data).toArray(String[]::new));
    assertEquals("C:\\Git\\bin\\bash.exe --rcfile \"" + rc + "\" -i", joined);
    String relaunch = Shells.line(GITBASH, "claude", false, data).get(6);
    assertTrue(relaunch.endsWith("exec 'C:\\Git\\bin\\bash.exe' --rcfile " + Shells.posixQuote(rc) + " -i"), relaunch);
    assertTrue(relaunch.contains("/données d'\\''essai/shell/bash-login' -i"), relaunch);
  }

  // Fichiers de Younesh absents (pas écrits) : zsh et bash gardent leur démarrage habituel, profil compris.
  @Test
  void withoutTheGeneratedFilesZshAndBashStayAsBefore(@TempDir Path data) {
    assertEquals(Shells.commandLine(BASH, null), Shells.line(BASH, null, true, data));
    assertEquals(Shells.commandLine(BASH, "claude"), Shells.line(BASH, "claude", false, data));
    assertEquals(Shells.commandLine(GITBASH, "claude"), Shells.line(GITBASH, "claude", false, data));
    assertEquals(Shells.commandLine(ZSH, "claude"), Shells.line(ZSH, "claude", false, data));
  }

  @Test
  void fishAndWslStayAsBefore() {
    Path data = Path.of("données");
    assertEquals(Shells.commandLine(FISH, "claude"), Shells.line(FISH, "claude", false, data));
    assertEquals(Shells.commandLine(FISH, null), Shells.line(FISH, null, true, data));
    assertEquals(Shells.commandLine(WSL, "claude"), Shells.line(WSL, "claude", false, data));
    assertEquals(List.of("wsl.exe"), Shells.line(WSL, null, true, data));
  }

  @Test
  void shellFamilies() {
    assertTrue(Shells.isBash(BASH));
    assertTrue(Shells.isBash(GITBASH));
    assertFalse(Shells.isBash(WSL));
    assertTrue(Shells.isZsh(ZSH));
    assertFalse(Shells.isZsh(FISH));
    assertFalse(Shells.isBash(PWSH));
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

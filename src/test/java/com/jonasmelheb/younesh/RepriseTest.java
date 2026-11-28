package com.jonasmelheb.younesh;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class RepriseTest {
  private static final String A = "11111111-2222-3333-4444-555555555555", B = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";

  @TempDir
  Path dir;

  // Un dossier de données comme celui d'un utilisateur au nom composé : espace, apostrophe et accent.
  private Path data() throws IOException {
    return Files.createDirectories(dir.resolve("Données d'essai"));
  }

  private static Store.Session session(String kind) {
    Store.Session s = new Store.Session();
    s.kind = kind;
    return s;
  }

  // ---------- réglages du hook ----------

  private static JsonObject hookOf(String json) {
    JsonArray start = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("hooks").getAsJsonArray("SessionStart");
    assertEquals(1, start.size());
    JsonArray hooks = start.get(0).getAsJsonObject().getAsJsonArray("hooks");
    assertEquals(1, hooks.size());
    return hooks.get(0).getAsJsonObject();
  }

  private static List<String> args(JsonObject hook) {
    List<String> out = new ArrayList<>();
    hook.getAsJsonArray("args").forEach(a -> out.add(a.getAsString()));
    return out;
  }

  @Test
  void hookForMacAndLinuxRunsShWithoutAShellAround() {
    JsonObject hook = hookOf(Reprise.hookJson(false));
    assertEquals("command", hook.get("type").getAsString());
    assertEquals("/bin/sh", hook.get("command").getAsString());
    assertEquals(List.of("-c", Reprise.SH_HOOK), args(hook));
  }

  @Test
  void hookForWindowsRunsPowerShellByItsFullPath() {
    JsonObject hook = hookOf(Reprise.hookJson(true));
    String ps = hook.get("command").getAsString();
    assertTrue(ps.endsWith("powershell.exe") && ps.contains("WindowsPowerShell"), ps);
    assertEquals(List.of("-NoProfile", "-NonInteractive", "-Command", Reprise.PS_HOOK), args(hook));
    // Pas de " : Claude Code (libuv) les échapperait, mais un seul argument sans eux ne peut pas se couper.
    assertFalse(Reprise.PS_HOOK.contains("\""));
    assertTrue(Reprise.PS_HOOK.startsWith("$ProgressPreference = 'SilentlyContinue'; try {") && Reprise.PS_HOOK.endsWith("exit 0"));
  }

  @Test
  void hookJsonKeepsApostrophesAsTheyAre() {
    String json = Reprise.hookJson("/bin/sh", List.of("-c", "echo 'x' <y> & z"));
    assertTrue(json.contains("echo 'x' <y> & z"), json);
  }

  @Test
  void installWritesTheHookAndTheShellFiles() throws IOException {
    Path data = data();
    Reprise.install(data);
    assertTrue(Files.isDirectory(data.resolve("claude-ids")));
    assertEquals(Reprise.hookJson(Shells.WIN), Files.readString(data.resolve("claude-hook.json")));
    for (String f : List.of(".zshenv", ".zprofile", ".zshrc", ".zlogin")) assertTrue(Files.isRegularFile(data.resolve("shell/zsh/" + f)), f);
    assertTrue(Files.readString(data.resolve("shell/zsh/.zshrc")).contains(Shells.POSIX_CLAUDE));
    assertTrue(Files.readString(data.resolve("shell/bashrc")).contains(". ~/.bashrc"));
    assertTrue(Files.readString(data.resolve("shell/bash-login")).contains(". ~/.bash_profile"));
    assertFalse(Files.readString(data.resolve("shell/bash-login")).contains(".bashrc"));
    Reprise.install(data);   // réécrit sans erreur
    assertFalse(Files.readString(data.resolve("shell/bashrc")).contains("\r"));
  }

  // ---------- ids notés par le hook ----------

  @Test
  void readIdKeepsOnlyAValidUuid() throws IOException {
    Path data = data();
    Store.Session s = session("shell");
    assertNull(Reprise.readId(data, s.id));
    Files.createDirectories(Reprise.ids(data));
    Files.writeString(Reprise.idFile(data, s.id), A + "\n");
    assertEquals(A, Reprise.readId(data, s.id));
    Files.writeString(Reprise.idFile(data, s.id), "pas un id");
    assertNull(Reprise.readId(data, s.id));
    assertNull(Reprise.readId(data, "../younesh.json"));
  }

  @Test
  void forgetAndPruneRemoveOnlyTheGoneDiscussions() throws IOException {
    Path data = data();
    Files.createDirectories(Reprise.ids(data));
    Store.Session kept = session("shell"), closed = session("claude"), gone = session("shell"), deleted = session("shell");
    for (Store.Session s : List.of(kept, closed, gone, deleted)) Files.writeString(Reprise.idFile(data, s.id), A);
    Reprise.forget(data, deleted.id);
    assertFalse(Files.exists(Reprise.idFile(data, deleted.id)));
    Reprise.prune(data, Set.of(kept.id, closed.id));
    assertTrue(Files.exists(Reprise.idFile(data, kept.id)));
    assertTrue(Files.exists(Reprise.idFile(data, closed.id)));
    assertFalse(Files.exists(Reprise.idFile(data, gone.id)));
  }

  // ---------- transcripts ----------

  private Map<String, String> config(String... transcripts) throws IOException {
    Path config = dir.resolve("config claude");
    Files.createDirectories(config.resolve("projects/-autre"));
    for (String id : transcripts) Files.writeString(Files.createDirectories(config.resolve("projects/-un-projet")).resolve(id + ".jsonl"), "");
    return Map.of("CLAUDE_CONFIG_DIR", config.toString());
  }

  @Test
  void transcriptIsFoundByItsNameInAnyProject() throws IOException {
    Map<String, String> env = config(A);
    assertTrue(Reprise.transcript(env, A));
    assertFalse(Reprise.transcript(env, B));
    assertFalse(Reprise.transcript(env, "../" + A));
    assertFalse(Reprise.transcript(Map.of("CLAUDE_CONFIG_DIR", dir.resolve("absent").toString()), A));
  }

  @Test
  void claudeDiscussionTakesTheIdNotedByTheHook() throws IOException {
    Path data = data();
    Map<String, String> env = config(B);
    Store.Session s = session("claude");
    s.claudeId = A;
    Shells.Claude c = Reprise.claude(data, s, env);
    assertEquals(new Shells.Claude(Reprise.hook(data).toString(), A, false), c);
    Files.createDirectories(Reprise.ids(data));
    Files.writeString(Reprise.idFile(data, s.id), B);
    c = Reprise.claude(data, s, env);
    assertEquals(B, s.claudeId);
    assertEquals(B, c.id());
    assertTrue(c.exists());
  }

  @Test
  void shellDiscussionKnowsOnlyTheHookId() throws IOException {
    Path data = data();
    Map<String, String> env = config(A);
    Store.Session s = session("shell");
    assertEquals(new Shells.Claude(Reprise.hook(data).toString(), null, false), Reprise.claude(data, s, env));
    Files.createDirectories(Reprise.ids(data));
    Files.writeString(Reprise.idFile(data, s.id), A);
    assertEquals(new Shells.Claude(Reprise.hook(data).toString(), A, true), Reprise.claude(data, s, env));
    assertNull(s.claudeId);
  }

  // ---------- quelles discussions, quel environnement ----------

  private static final Shells.Shell ZSH = new Shells.Shell("zsh", "zsh", "/bin/zsh", List.of("-l"), "posix");
  private static final Shells.Shell PWSH = new Shells.Shell("pwsh", "PowerShell 7", "pwsh.exe", List.of("-NoLogo"), "powershell");
  private static final Shells.Shell WSL = new Shells.Shell("wsl", "WSL", "wsl.exe", List.of(), "posix");

  @Test
  void onlyLocalClaudeAndShellDiscussionsAreHooked() {
    assertTrue(Reprise.hooked(session("shell"), PWSH));
    assertTrue(Reprise.hooked(session("claude"), ZSH));
    assertFalse(Reprise.hooked(session("claude"), WSL));
    assertFalse(Reprise.hooked(session("shell"), null));
    Store.Session ssh = session("ssh");
    ssh.ssh = new Store.SshRef();
    assertFalse(Reprise.hooked(ssh, PWSH));
    Store.Session sbx = session("sandbox");
    sbx.sbx = new Store.SbxRef("demo", true);
    assertFalse(Reprise.hooked(sbx, PWSH));
    Store.Session helper = session("shell");
    helper.helper = "Préparation du poste (sbx)";
    assertFalse(Reprise.hooked(helper, PWSH));
  }

  @Test
  void envGivesTheIdFileAndTheSettings() throws IOException {
    Path data = data();
    Store.Session s = session("shell");
    Map<String, String> env = Reprise.env(data, s, PWSH, Map.of("ZDOTDIR", "/ailleurs"));
    assertEquals(Map.of("YOUNESH_ID_FILE", data.resolve("claude-ids").resolve(s.id).toString(),
      "YOUNESH_CLAUDE_SETTINGS", data.resolve("claude-hook.json").toString()), env);
  }

  @Test
  void envOfZshPointsZdotdirToYouneshAndKeepsTheUserOne() throws IOException {
    Path data = data();
    assertEquals(Set.of("YOUNESH_ID_FILE", "YOUNESH_CLAUDE_SETTINGS"), Reprise.env(data, session("shell"), ZSH, Map.of()).keySet());   // pas encore écrits
    Reprise.install(data);
    assertTrue(Reprise.zshReady(data));
    assertTrue(Reprise.bashReady(data, true) && Reprise.bashReady(data, false));
    String zsh = data.resolve("shell").resolve("zsh").toString();
    Map<String, String> env = Reprise.env(data, session("shell"), ZSH, Map.of("ZDOTDIR", "/home/moi/.config/zsh"));
    assertEquals(zsh, env.get("ZDOTDIR"));
    assertEquals(zsh, env.get("YOUNESH_ZDOTDIR"));
    assertEquals("/home/moi/.config/zsh", env.get("YOUNESH_USER_ZDOTDIR"));
    assertFalse(Reprise.env(data, session("shell"), ZSH, Map.of()).containsKey("YOUNESH_USER_ZDOTDIR"));
    assertFalse(Reprise.env(data, session("shell"), ZSH, Map.of("ZDOTDIR", zsh)).containsKey("YOUNESH_USER_ZDOTDIR"));
  }

  // ---------- pour de vrai : sh, zsh et bash (Mac et Linux) ----------

  private static String run(List<String> cmd, Map<String, String> env, String stdin) throws Exception {
    ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
    pb.environment().clear();
    pb.environment().putAll(env);
    Process p = pb.start();
    p.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
    p.getOutputStream().close();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertTrue(p.waitFor(10, TimeUnit.SECONDS));
    assertEquals(0, p.exitValue());
    return out;
  }

  private List<String> installedHook(Path data) throws IOException {
    Reprise.install(data);
    JsonObject hook = hookOf(Files.readString(Reprise.hook(data)));
    List<String> cmd = new ArrayList<>(List.of(hook.get("command").getAsString()));
    cmd.addAll(args(hook));
    return cmd;
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void shHookWritesTheSessionIdAndNothingElse() throws Exception {
    Path data = data();
    List<String> hook = installedHook(data);
    Path file = Reprise.idFile(data, Store.uid());
    Map<String, String> env = Map.of("PATH", "/usr/bin:/bin", "YOUNESH_ID_FILE", file.toString());
    String json = "{\"session_id\":\"" + A + "\",\"transcript_path\":\"/x/" + A + ".jsonl\",\"hook_event_name\":\"SessionStart\",\"source\":\"startup\"}";
    assertEquals("", run(hook, env, json));
    assertEquals(A, Files.readString(file));
    // /clear : nouvel id, avec des espaces autour des deux-points.
    assertEquals("", run(hook, env, "{\"hook_event_name\": \"SessionStart\", \"session_id\" : \"" + B + "\", \"source\": \"clear\"}\n"));
    assertEquals(B, Files.readString(file));
    // Rien d'écrit pour ce qui n'est pas un id, ni sans fichier, ni quand le dossier manque.
    assertEquals("", run(hook, env, "{\"session_id\":\"pas-un-id\"}"));
    assertEquals(B, Files.readString(file));
    assertEquals("", run(hook, Map.of("PATH", "/usr/bin:/bin"), json));
    Path missing = dir.resolve("absent").resolve("id");
    assertEquals("", run(hook, Map.of("PATH", "/usr/bin:/bin", "YOUNESH_ID_FILE", missing.toString()), json));
    assertFalse(Files.exists(missing));
  }

  // Un faux claude qui affiche ses arguments : la fonction est essayée sans lancer Claude Code.
  private Path fakeClaude() throws IOException {
    Path bin = Files.createDirectories(dir.resolve("bin"));
    Path claude = Files.writeString(bin.resolve("claude"), "#!/bin/sh\nprintf 'ARGS:'; for a in \"$@\"; do printf '[%s]' \"$a\"; done; echo\n");
    Files.setPosixFilePermissions(claude, PosixFilePermissions.fromString("rwxr-xr-x"));
    return bin;
  }

  // Le shell tourne dans un vrai pseudo-terminal (pty4j), avec un HOME de test : interactif comme dans Younesh.
  private static String inPty(List<String> cmd, Map<String, String> env, Path cwd, String input) throws Exception {
    PtyProcess p = new PtyProcessBuilder(cmd.toArray(String[]::new)).setEnvironment(env).setDirectory(cwd.toString())
      .setInitialColumns(1000).setInitialRows(50).start();
    StringBuilder out = new StringBuilder();
    Thread reader = new Thread(() -> {
      try (InputStream in = p.getInputStream()) {
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) synchronized (out) {
          out.append(new String(buf, 0, n, StandardCharsets.UTF_8));
        }
      } catch (IOException ignored) {
      }
    });
    reader.setDaemon(true);
    reader.start();
    p.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
    p.getOutputStream().flush();
    boolean done = p.waitFor(20, TimeUnit.SECONDS);
    if (!done) p.destroyForcibly();
    reader.join(2000);
    synchronized (out) {
      assertTrue(done, "le shell ne s'est pas arrêté :\n" + out);
      return out.toString().replace("\r", "");
    }
  }

  private Map<String, String> shellEnv(Path home, Path bin, Map<String, String> younesh) {
    Map<String, String> env = new HashMap<>(younesh);
    env.put("HOME", home.toString());
    env.put("PATH", bin + ":/usr/bin:/bin");
    env.put("TERM", "dumb");
    env.put("LANG", "en_US.UTF-8");
    return env;
  }

  private static final String CHECK = "claude --resume abc; claude --settings mien -p; echo \"fin-$((40+2)) zdotdir=${ZDOTDIR-aucun}\"; exit\n";

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void zshDefinesClaudeAfterTheUserFiles() throws Exception {
    assumeTrue(Files.isExecutable(Path.of("/bin/zsh")), "pas de zsh");
    Path data = data(), home = Files.createDirectories(dir.resolve("maison"));
    Reprise.install(data);
    Files.writeString(home.resolve(".zshenv"), "export VU_ENV=1\n");
    Files.writeString(home.resolve(".zprofile"), "export VU_PROFILE=1\n");
    Files.writeString(home.resolve(".zshrc"), "export VU_RC=1\nalias claude='claude --model x'\n");
    Files.writeString(home.resolve(".zlogin"), "export VU_LOGIN=1\n");
    Map<String, String> env = shellEnv(home, fakeClaude(), Reprise.env(data, session("shell"), ZSH, Map.of()));
    String hook = data.resolve("claude-hook.json").toString();

    String out = inPty(Shells.line(ZSH, null, true, data), env, home, "echo \"vus=$VU_ENV$VU_PROFILE$VU_RC$VU_LOGIN\"; " + CHECK);
    assertTrue(out.contains("vus=1111"), out);
    assertTrue(out.contains("ARGS:[--settings][" + hook + "][--model][x][--resume][abc]"), out);
    assertTrue(out.contains("ARGS:[--model][x][--settings][mien][-p]"), out);
    assertTrue(out.contains("fin-42 zdotdir=aucun"), out);   // le ZDOTDIR de l'utilisateur lui est rendu
    // L'invite annonce le dossier (sur Mac, $PWD peut passer par /private, le vrai chemin du dossier temporaire).
    assertTrue(out.contains("\u001b]9;9;" + home + "\u001b\\") || out.contains("\u001b]9;9;" + home.toRealPath() + "\u001b\\"), out);

    // Commande de démarrage, puis le shell relancé par exec : la fonction y est toujours.
    String startup = "echo \"debut-$((1+1))\"";
    out = inPty(Shells.line(ZSH, startup, false, data), env, home, CHECK);
    assertTrue(out.contains("debut-2"), out);
    assertTrue(out.contains("ARGS:[--settings][" + hook + "][--model][x][--resume][abc]"), out);
    assertTrue(out.contains("fin-42 zdotdir=aucun"), out);
  }

  // Comme le /etc/zshrc d'Apple, lu pendant que ZDOTDIR est celui de Younesh : HISTFILE=${ZDOTDIR:-$HOME}/.zsh_history.
  @Test
  @DisabledOnOs(OS.WINDOWS)
  void zshKeepsTheHistoryOfTheUser() throws Exception {
    assumeTrue(Files.isExecutable(Path.of("/bin/zsh")), "pas de zsh");
    Path data = data(), home = Files.createDirectories(dir.resolve("maison"));
    Reprise.install(data);
    Map<String, String> env = shellEnv(home, fakeClaude(), Reprise.env(data, session("shell"), ZSH, Map.of()));
    env.put("HISTFILE", Reprise.zshDir(data).resolve(".zsh_history").toString());   // ce que pose le fichier du système
    String out = inPty(Shells.line(ZSH, null, true, data), env, home, "echo \"hist=$HISTFILE\"; exit\n");
    assertTrue(out.contains("\nhist=" + home.resolve(".zsh_history") + "\n"), out);
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void zshKeepsAZdotdirChangedByTheUser() throws Exception {
    assumeTrue(Files.isExecutable(Path.of("/bin/zsh")), "pas de zsh");
    Path data = data(), home = Files.createDirectories(dir.resolve("maison"));
    Path conf = Files.createDirectories(home.resolve(".config/zsh"));
    Reprise.install(data);
    Files.writeString(home.resolve(".zshenv"), "ZDOTDIR=$HOME/.config/zsh\n");
    Files.writeString(conf.resolve(".zshrc"), "export VU_RC=1\n");
    Map<String, String> env = shellEnv(home, fakeClaude(), Reprise.env(data, session("shell"), ZSH, Map.of()));
    String out = inPty(Shells.line(ZSH, null, true, data), env, home, "echo \"vu=$VU_RC\"; " + CHECK);
    assertTrue(out.contains("vu=1"), out);
    assertTrue(out.contains("fin-42 zdotdir=" + conf), out);
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void bashLoginReadsTheProfileThenDefinesClaude() throws Exception {
    Path bash = Path.of("/bin/bash");
    assumeTrue(Files.isExecutable(bash), "pas de bash");
    Shells.Shell sh = new Shells.Shell("bash", "bash", bash.toString(), List.of("-l"), "posix");
    Path data = data(), home = Files.createDirectories(dir.resolve("maison"));
    Reprise.install(data);
    Files.writeString(home.resolve(".bash_profile"), "export VU_PROFILE=1\n");
    Files.writeString(home.resolve(".bashrc"), "export VU_RC=1\n");
    Map<String, String> env = shellEnv(home, fakeClaude(), Reprise.env(data, session("shell"), sh, Map.of()));
    String hook = data.resolve("claude-hook.json").toString();

    String out = inPty(Shells.line(sh, null, true, data), env, home, "echo \"vus=${VU_PROFILE}-${VU_RC:-non}\"; " + CHECK);
    assertTrue(out.contains("vus=1-non"), out);   // un shell de login lit .bash_profile, pas .bashrc
    assertTrue(out.contains("ARGS:[--settings][" + hook + "][--resume][abc]"), out);
    assertTrue(out.contains("ARGS:[--settings][mien][-p]"), out);

    out = inPty(Shells.line(sh, "echo \"debut-$((1+1))\"", false, data), env, home, CHECK);
    assertTrue(out.contains("debut-2"), out);
    assertTrue(out.contains("ARGS:[--settings][" + hook + "][--resume][abc]"), out);
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  void bashWithoutLoginReadsTheBashrc() throws Exception {
    Path bash = Path.of("/bin/bash");
    assumeTrue(Files.isExecutable(bash), "pas de bash");
    Shells.Shell sh = new Shells.Shell("bash", "bash", bash.toString(), List.of(), "posix");
    Path data = data(), home = Files.createDirectories(dir.resolve("maison"));
    Reprise.install(data);
    Files.writeString(home.resolve(".bashrc"), "export VU_RC=1\n");
    Map<String, String> env = shellEnv(home, fakeClaude(), Reprise.env(data, session("shell"), sh, Map.of()));
    String out = inPty(Shells.line(sh, null, false, data), env, home, "echo \"vu=$VU_RC\"; " + CHECK);
    assertTrue(out.contains("vu=1"), out);
    assertTrue(out.contains("ARGS:[--settings][" + data.resolve("claude-hook.json") + "][--resume][abc]"), out);
  }
}

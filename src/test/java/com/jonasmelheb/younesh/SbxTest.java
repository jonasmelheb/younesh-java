package com.jonasmelheb.younesh;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SbxTest {
  private static final Shells.Shell BASH = new Shells.Shell("bash", "bash", "/bin/bash", List.of("-l"), "posix");
  private static final Shells.Shell PWSH = new Shells.Shell("pwsh", "PowerShell 7", "pwsh.exe", List.of("-NoLogo"), "powershell");

  @TempDir
  Path dir;

  // ---------- slug ----------

  @Test
  void slugLowercasesAndReplacesSeparators() {
    assertEquals("mon-projet", Sbx.slug("Mon Projet"));
    assertEquals("a-b", Sbx.slug("  --a__b--  "));
  }

  @Test
  void slugRemovesAccents() {
    assertEquals("elephant-rose", Sbx.slug("Éléphant Rose !"));
  }

  @Test
  void slugFallsBackToProjet() {
    assertEquals("projet", Sbx.slug(null));
    assertEquals("projet", Sbx.slug(""));
    assertEquals("projet", Sbx.slug("!!!"));
  }

  // ---------- fill ----------

  @Test
  void fillReplacesKnownVariables() {
    assertEquals("sbx run --name=demo \"C:\\x\"", Sbx.fill("sbx run --name={projet} {dossier}", Map.of("projet", "demo", "dossier", "\"C:\\x\"")));
  }

  @Test
  void fillKeepsUnknownVariablesAndSecrets() {
    assertEquals("a {inconnu} b {secret:TOKEN}", Sbx.fill("a {inconnu} b {secret:TOKEN}", Map.of("projet", "demo")));
  }

  @Test
  void fillInsertsValuesLiterally() {
    assertEquals("x $1 \\y", Sbx.fill("x {projet}", Map.of("projet", "$1 \\y")));
  }

  // ---------- configuration ----------

  @Test
  void defaultsAreTheBuiltInConfig() {
    Sbx.Config cfg = Sbx.defaults();
    assertEquals("younesh-sbx", cfg.format);
    assertEquals(1, cfg.version);
    assertEquals("sbx run --name={projet} --clone claude .", cfg.cli.create);
    assertEquals("sbx run --name={projet}", cfg.cli.open);
    assertEquals("sbx exec -it {projet} bash -lc \"{script}\"", cfg.cli.exec);
    assertEquals("sbx rm {projet}", cfg.cli.remove);
    assertEquals(List.of("version", "login", "network"), cfg.setup.stream().map(s -> s.id).toList());
    assertEquals(List.of("claude-update", "tz"), cfg.installs.stream().map(i -> i.id).toList());
  }

  @Test
  void configUsesDefaultsWhenNothingIsSaved() {
    Sbx.Config cfg = Sbx.config(new Store.Settings());
    assertEquals("sbx rm {projet}", cfg.cli.remove);
  }

  @Test
  void configKeepsTheSavedOneAndMigratesTheDeprecatedOpen() {
    Store.Settings st = new Store.Settings();
    st.sbx = Sbx.defaults();
    st.sbx.cli.open = " sbx run {projet} ";
    Sbx.Config cfg = Sbx.config(st);
    assertSame(st.sbx, cfg);
    assertEquals("sbx run --name={projet}", cfg.cli.open);
  }

  @Test
  void problemAcceptsTheDefaultConfig() {
    assertNull(Sbx.problem(new Gson().toJsonTree(Sbx.defaults())));
  }

  @Test
  void problemRejectsNonObjects() {
    assertEquals("Le fichier doit contenir un objet JSON.", Sbx.problem(null));
    assertEquals("Le fichier doit contenir un objet JSON.", Sbx.problem(JsonParser.parseString("[]")));
  }

  @Test
  void problemNamesTheFirstMissingCommand() {
    assertEquals("Il manque la commande cli.create.", Sbx.problem(JsonParser.parseString("{}")));
    assertEquals("Il manque la commande cli.open.", Sbx.problem(JsonParser.parseString("{\"cli\": {\"create\": \"c\", \"open\": 3}}")));
  }

  @Test
  void problemRequiresScriptInExec() {
    String json = "{\"cli\": {\"create\": \"c\", \"open\": \"o\", \"exec\": \"e\", \"remove\": \"r\"}, \"setup\": [], \"installs\": []}";
    assertEquals("cli.exec doit contenir {script}.", Sbx.problem(JsonParser.parseString(json)));
  }

  @Test
  void problemChecksSetupAndInstallLists() {
    String cli = "\"cli\": {\"create\": \"c\", \"open\": \"o\", \"exec\": \"e {script}\", \"remove\": \"r\"}";
    assertEquals("« setup » doit être une liste.", Sbx.problem(JsonParser.parseString("{" + cli + ", \"setup\": {}, \"installs\": []}")));
    assertEquals("Chaque élément de « installs » doit avoir id, label et script.",
      Sbx.problem(JsonParser.parseString("{" + cli + ", \"setup\": [], \"installs\": [{\"id\": \"a\", \"label\": \"A\"}]}")));
    assertNull(Sbx.problem(JsonParser.parseString("{" + cli + ", \"setup\": [{\"id\": \"s\", \"label\": \"S\", \"cmd\": \"x\"}], \"installs\": []}")));
  }

  // ---------- scripts d'installation ----------

  @Test
  void innerScriptUnwrapsSbxExecWithShell() {
    assertEquals("apt install x", Sbx.innerScript("sbx exec -it demo bash -lc 'apt install x'"));
    assertEquals("echo \"hi\"", Sbx.innerScript("  sbx exec demo sh -c \"echo \"hi\"\""));
  }

  @Test
  void innerScriptDropsSbxExecPrefix() {
    assertEquals("claude update", Sbx.innerScript("sbx exec -it demo claude update"));
  }

  @Test
  void innerScriptKeepsOtherLines() {
    assertEquals("echo a\n\ncd /tmp", Sbx.innerScript("echo a\n\nsbx exec -it demo cd /tmp"));
  }

  @Test
  void installCommandEncodesTheScriptInBase64() {
    Sbx.Install it = new Sbx.Install();
    it.id = "up";
    it.label = "Mettre \"à jour\"";
    it.script = "sbx exec -it demo claude update";
    String cmd = Sbx.installCommand(Sbx.defaults(), "demo", List.of(it));

    Matcher m = Pattern.compile("^sbx exec -it demo bash -lc \"echo (\\S+) \\| base64 -d > /tmp/younesh-install\\.sh && bash /tmp/younesh-install\\.sh\"$").matcher(cmd);
    assertTrue(m.matches(), cmd);
    String script = new String(Base64.getDecoder().decode(m.group(1)), StandardCharsets.UTF_8);
    assertEquals(String.join("\n",
      "set -e",
      "echo; echo \"==> Mettre à jour\"",
      "claude update",
      "echo; echo \"==> Installation terminée. Relance Claude : clic droit sur la sandbox, Rouvrir Claude.\""), script);
  }

  // ---------- démarrage ----------

  private Store.Session session(boolean created) {
    Store.Session s = new Store.Session();
    s.kind = "sandbox";
    s.cwd = dir.toString();
    s.sbx = new Store.SbxRef("demo", created);
    return s;
  }

  @Test
  void startupCreatesWithoutCloneOutsideAGitRepo() {
    assertEquals("sbx run --name=demo claude .", Sbx.startup(Sbx.defaults(), session(false), BASH));
  }

  @Test
  void startupCreatesWithCloneInAGitRepo() throws IOException {
    Files.createDirectory(dir.resolve(".git"));
    assertEquals("sbx run --name=demo --clone claude .", Sbx.startup(Sbx.defaults(), session(false), BASH));
  }

  @Test
  void startupAddsTheChosenImage() throws IOException {
    Files.createDirectory(dir.resolve(".git"));
    Store.Session s = session(false);
    s.sbx.image = "docker/sandbox:1";
    assertEquals("sbx run --template=docker/sandbox:1 --name=demo --clone claude .", Sbx.startup(Sbx.defaults(), s, BASH));
  }

  @Test
  void startupReplacesOrRemovesATemplateAlreadyInCreate() {
    Sbx.Config cfg = Sbx.defaults();
    cfg.cli.create = "sbx run --template=old --name={projet} claude .";
    Store.Session s = session(false);
    s.sbx.image = "new";
    assertEquals("sbx run --template=new --name=demo claude .", Sbx.startup(cfg, s, BASH));
    s.sbx.image = "";
    assertEquals("sbx run --name=demo claude .", Sbx.startup(cfg, s, BASH));
  }

  @Test
  void startupQuotesTheFolder() {
    Sbx.Config cfg = Sbx.defaults();
    cfg.cli.create = "sbx create {projet} {dossier}";
    assertEquals("sbx create demo \"" + dir + "\"", Sbx.startup(cfg, session(false), BASH));
  }

  @Test
  void startupResumesTheLastConversation() {
    Store.Session s = session(true);
    assertEquals("sbx run --name=demo -- --continue || sbx run --name=demo", Sbx.startup(Sbx.defaults(), s, BASH));
    assertEquals("sbx run --name=demo -- --continue; if (-not $?) { sbx run --name=demo }", Sbx.startup(Sbx.defaults(), s, PWSH));
  }

  @Test
  void startupDoesNotResumeWithoutAConversation() {
    Store.Session s = session(true);
    s.sbx.talked = false;
    assertEquals("sbx run --name=demo", Sbx.startup(Sbx.defaults(), s, BASH));
  }

  @Test
  void startupDoesNotResumeWhenOpenAlreadyPassesArguments() {
    Sbx.Config cfg = Sbx.defaults();
    cfg.cli.open = "sbx run --name={projet} -- --model x";
    assertEquals("sbx run --name=demo -- --model x", Sbx.startup(cfg, session(true), BASH));
    cfg = Sbx.defaults();
    cfg.cli.create = "sbx run --name={projet} shell";
    assertEquals("sbx run --name=demo", Sbx.startup(cfg, session(true), BASH));
  }

  @Test
  void imageShowsTheRecordedOne() {
    Store.Session s = session(true);
    s.sbx.image = "";
    assertEquals("par défaut", Sbx.image(s));
    s.sbx.image = "docker/sandbox:1";
    assertEquals("docker/sandbox:1", Sbx.image(s));
    s.sbx = null;
    assertNull(Sbx.image(s));
  }

  private static final Shells.Shell CMD = new Shells.Shell("cmd", "Invite de commandes", "cmd.exe", List.of(), "cmd");

  @Test
  void secretCommandNamesTheVariableNeverTheValueThenClearsIt() {
    String cmd = "sbx secret set-custom --host git.example.com --env GITLAB_TOKEN --value {secret:GITLAB_TOKEN}";
    assertEquals("try { sbx secret set-custom --host git.example.com --env GITLAB_TOKEN --value $env:GITLAB_TOKEN }"
        + " finally { Remove-Item Env:GITLAB_TOKEN -ErrorAction SilentlyContinue }",
      Sbx.secretCommand(cmd, PWSH));
    assertEquals("sbx secret set-custom --host git.example.com --env GITLAB_TOKEN --value \"%GITLAB_TOKEN%\" & set \"GITLAB_TOKEN=\"",
      Sbx.secretCommand(cmd, CMD));
    assertEquals("sbx secret set-custom --host git.example.com --env GITLAB_TOKEN --value \"$GITLAB_TOKEN\"; unset GITLAB_TOKEN",
      Sbx.secretCommand(cmd, BASH));
  }

  @Test
  void secretCommandDropsQuotesHandlesSeveralAndLeavesPlainCommands() {
    assertEquals("try { login $env:A $env:B $env:A } finally { Remove-Item Env:A -ErrorAction SilentlyContinue; Remove-Item Env:B -ErrorAction SilentlyContinue }",
      Sbx.secretCommand("login '{secret:A}' \"{secret:B}\" {secret:A}", PWSH));
    assertEquals("login --user=\"$U\"; unset U", Sbx.secretCommand("login --user={secret:U}", BASH));
    assertEquals("login \"$A\" \"$B\"; unset A B", Sbx.secretCommand("login '{secret:A}' \"{secret:B}\"", BASH));
    assertEquals("sbx login", Sbx.secretCommand("sbx login", PWSH));
  }

  // Sous cmd, %NOM% reste entre guillemets : une valeur avec espace, & ou | ne coupe pas la commande.
  @Test
  void secretUnderCmdStaysBetweenDoubleQuotes() {
    assertEquals("login \"%T%\" & set \"T=\"", Sbx.secretCommand("login \"{secret:T}\"", CMD));
    assertEquals("login --t=\"%T%\" & set \"T=\"", Sbx.secretCommand("login --t={secret:T}", CMD));
    assertEquals("curl -H \"Authorization: Bearer %T%\" & set \"T=\"", Sbx.secretCommand("curl -H \"Authorization: Bearer {secret:T}\"", CMD));
  }

  // Dans un texte entre guillemets, la variable y est remplacée par le shell ; une lettre collée derrière ne
  // change pas son nom.
  @Test
  void secretInsideDoubleQuotesOrFollowedByLetters() {
    assertEquals("try { curl -H \"Authorization: Bearer $env:T\" } finally { Remove-Item Env:T -ErrorAction SilentlyContinue }",
      Sbx.secretCommand("curl -H \"Authorization: Bearer {secret:T}\"", PWSH));
    assertEquals("curl -H \"Authorization: Bearer $T\"; unset T", Sbx.secretCommand("curl -H \"Authorization: Bearer {secret:T}\"", BASH));
    assertEquals("try { x ${env:T}abc } finally { Remove-Item Env:T -ErrorAction SilentlyContinue }", Sbx.secretCommand("x {secret:T}abc", PWSH));
    assertEquals("x \"${T}\"abc; unset T", Sbx.secretCommand("x {secret:T}abc", BASH));
    // Une apostrophe dans un texte entre guillemets n'ouvre rien.
    assertNull(Sbx.secretProblem("echo \"it's {secret:T}\"", PWSH));
  }

  // Entre apostrophes, aucun shell ne remplace la variable : la commande partirait avec « $env:T » littéral.
  @Test
  void secretInsideSingleQuotedTextIsRefusedWithAMessage() {
    String cmd = "curl -H 'Authorization: Bearer {secret:T}' https://example.com";
    for (Shells.Shell sh : List.of(PWSH, CMD, BASH)) {
      String problem = Sbx.secretProblem(cmd, sh);
      assertNotNull(problem, sh.name());
      assertTrue(problem.contains("{secret:T}") && problem.contains("apostrophes"), problem);
      assertThrows(IllegalArgumentException.class, () -> Sbx.secretCommand(cmd, sh));
    }
    // '{secret:T}' seul entre ses apostrophes reste accepté : elles sont retirées, comme avant.
    assertNull(Sbx.secretProblem("login '{secret:T}'", PWSH));
    // Une apostrophe échappée n'ouvre pas de texte.
    assertNull(Sbx.secretProblem("echo it\\'s {secret:T}", BASH));
    assertNull(Sbx.secretProblem("echo it`'s {secret:T}", PWSH));
    assertNull(Sbx.secretProblem("sbx login", BASH));
  }

  // \\ (bash) et ` (PowerShell) échappent aussi hors guillemets, jamais entre apostrophes.
  @Test
  void escapesCountOutsideQuotesTooNeverInsideApostrophes() {
    // bash : 'it'\\''s …' reste un seul texte entre apostrophes, le secret n'y serait pas remplacé.
    String bash = "echo 'it'\\''s {secret:T}'";
    assertNotNull(Sbx.secretProblem(bash, BASH));
    assertNotNull(Sbx.secretProblem(bash));
    assertThrows(IllegalArgumentException.class, () -> Sbx.secretCommand(bash, BASH));
    // PowerShell : `' est une apostrophe écrite, '{secret:T}' est le secret seul entre apostrophes, retirées.
    String pwsh = "echo `' '{secret:T}'";
    assertNull(Sbx.secretProblem(pwsh, PWSH));
    assertNull(Sbx.secretProblem(pwsh));
    assertEquals("try { echo `' $env:T } finally { Remove-Item Env:T -ErrorAction SilentlyContinue }", Sbx.secretCommand(pwsh, PWSH));
    // Hors guillemets, \\" et `" ne commencent pas un texte entre guillemets.
    assertEquals("echo \\\" \"$T\"; unset T", Sbx.secretCommand("echo \\\" {secret:T}", BASH));
    assertEquals("try { echo `\" $env:T } finally { Remove-Item Env:T -ErrorAction SilentlyContinue }", Sbx.secretCommand("echo `\" {secret:T}", PWSH));
    // Entre apostrophes, \\ n'échappe rien en bash : 'a\\' ferme bien le texte, le secret qui suit est seul.
    assertEquals("echo 'a\\' \"$T\"; unset T", Sbx.secretCommand("echo 'a\\' {secret:T}", BASH));
  }

  // Sans shell connu (configuration), refusé dès qu'une des trois lectures voit des apostrophes.
  @Test
  void configWithASecretBetweenApostrophesIsRefused() {
    String bash = "echo 'it'\\''s {secret:T}'";
    // Lu comme cmd (^ seulement), le secret paraît seul : c'est la lecture bash qui le refuse.
    assertNull(Sbx.secretProblem(bash, CMD));
    assertTrue(Sbx.secretProblem(bash).contains("{secret:T} est entre apostrophes"));
    String json = "{\"cli\": {\"create\": \"c\", \"open\": \"o\", \"exec\": \"x {script}\", \"remove\": \"r\"},"
      + " \"setup\": [{\"id\": \"s\", \"label\": \"S\", \"cmd\": " + new Gson().toJson(bash) + "}], \"installs\": []}";
    String problem = Sbx.problem(JsonParser.parseString(json));
    assertTrue(problem != null && problem.startsWith("Étape « S » : {secret:T} est entre apostrophes"), problem);
    assertNull(Sbx.problem(JsonParser.parseString(json.replace(new Gson().toJson(bash), "\"sbx login --token {secret:T}\""))));
  }

  private static Sbx.Step step(String cmd) {
    Sbx.Step st = new Sbx.Step();
    st.id = "gl";
    st.label = "Jeton";
    st.cmd = cmd;
    return st;
  }

  // runSetupStep avec des faux : ce qui est demandé, lancé, coché et affiché.
  @Test
  void setupStepRefusedBeforeAskingTheSecretAndNotChecked() {
    List<String> seen = new java.util.ArrayList<>();
    boolean ran = Sbx.runSetupStep(step("echo 'it'\\''s {secret:T}'"), BASH, p -> seen.add("refus"), c -> {
      seen.add("demande");
      return Map.of("T", "jeton");
    }, x -> seen.add("lancé"), m -> seen.add("toast"), () -> seen.add("coché"));
    assertFalse(ran);
    assertEquals(List.of("refus"), seen);
  }

  @Test
  void setupStepLaunchErrorIsShownAndStepNotChecked() {
    List<String> seen = new java.util.ArrayList<>();
    boolean ran = Sbx.runSetupStep(step("sbx login --token {secret:T}"), PWSH, p -> seen.add("refus"), c -> Map.of("T", "jeton"),
      x -> {
        throw new IllegalStateException("shell introuvable");
      }, seen::add, () -> seen.add("coché"));
    assertFalse(ran);
    assertEquals(List.of("Étape « Jeton » : shell introuvable"), seen);
  }

  @Test
  void setupStepCheckedOnceLaunchedAndNothingIfCancelled() {
    List<String> seen = new java.util.ArrayList<>();
    List<Map<String, String>> launched = new java.util.ArrayList<>();
    assertTrue(Sbx.runSetupStep(step("sbx login --token {secret:T}"), PWSH, seen::add, c -> Map.of("T", "jeton"),
      launched::add, seen::add, () -> seen.add("coché")));
    assertEquals(List.of("coché"), seen);
    assertEquals(List.of(Map.of("T", "jeton")), launched);
    seen.clear();
    assertFalse(Sbx.runSetupStep(step("sbx login --token {secret:T}"), PWSH, seen::add, c -> null,
      x -> seen.add("lancé"), seen::add, () -> seen.add("coché")));
    assertEquals(List.of(), seen);
  }

  // Ctrl+C pendant la commande : en PowerShell, finally efface quand même la variable.
  @Test
  void powershellClearsTheSecretEvenAfterCtrlC() {
    String typed = Sbx.secretCommand("sbx secret set x --value {secret:T}; sbx version", PWSH);
    assertTrue(typed.startsWith("try { sbx secret set x --value $env:T; sbx version }"), typed);
    assertTrue(typed.endsWith("finally { Remove-Item Env:T -ErrorAction SilentlyContinue }"), typed);
  }

  @Test
  void adminCommandOpensAnAdminPowerShellWithTheCommandEncodedIntact() {
    String ps = "C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe";
    String cmd = "Install-Module -Name Microsoft.WinGet.Client -Force; Write-Output \"fini $env:USERNAME\"";
    List<String> line = Sbx.adminCommand(ps, cmd);
    assertEquals(List.of(ps, "-NoProfile", "-NonInteractive", "-Command"), line.subList(0, 4));
    Matcher m = Pattern.compile("^Start-Process -FilePath '\\Q" + ps + "\\E' -Verb RunAs -ArgumentList '-NoExit','-NoProfile','-EncodedCommand','([A-Za-z0-9+/=]+)'$").matcher(line.get(4));
    assertTrue(m.matches(), line.get(4));
    assertEquals(cmd, new String(Base64.getDecoder().decode(m.group(1)), StandardCharsets.UTF_16LE));
  }

  @Test
  void prereqsAreHypervisorThenWingetThenSbx() {
    assertEquals(List.of("windows-hyperv", "windows-winget", "windows-sbx"), Sbx.PREREQS.stream().map(s -> s.id).toList());
    assertTrue(Sbx.PREREQS.get(0).cmd.contains("Enable-WindowsOptionalFeature -Online -FeatureName HypervisorPlatform -All"));
    assertEquals("winget install -h Docker.sbx", Sbx.PREREQS.get(2).cmd);
  }
}

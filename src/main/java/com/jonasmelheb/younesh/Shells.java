package com.jonasmelheb.younesh;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// Shells installés sur le PC, et la ligne de commande pour lancer une discussion.
public final class Shells {
  public static final boolean WIN = System.getProperty("os.name").toLowerCase().contains("win");

  public record Shell(String id, String name, String path, List<String> args, String family) {
    @Override
    public String toString() {
      return name;
    }
  }

  private static List<Shell> cache;

  public static synchronized List<Shell> detect() {
    if (cache != null) return cache;
    List<Shell> shells = new ArrayList<>();
    if (WIN) {
      String sys = env("SystemRoot", "C:\\Windows");
      String pf = env("ProgramFiles", "C:\\Program Files");
      first(Path.of(pf, "PowerShell", "7", "pwsh.exe"), Path.of(pf, "PowerShell", "7-preview", "pwsh.exe"))
        .ifPresent(p -> shells.add(new Shell("pwsh", "PowerShell 7", p, List.of("-NoLogo"), "powershell")));
      shells.add(new Shell("powershell", "Windows PowerShell", Path.of(sys, "System32", "WindowsPowerShell", "v1.0", "powershell.exe").toString(), List.of("-NoLogo"), "powershell"));
      shells.add(new Shell("cmd", "Invite de commandes", Path.of(sys, "System32", "cmd.exe").toString(), List.of(), "cmd"));
      first(Path.of(pf, "Git", "bin", "bash.exe"), Path.of(env("LOCALAPPDATA", ""), "Programs", "Git", "bin", "bash.exe"))
        .ifPresent(p -> shells.add(new Shell("gitbash", "Git Bash", p, List.of("--login", "-i"), "posix")));
      Path wsl = Path.of(sys, "System32", "wsl.exe");
      if (Files.exists(wsl)) shells.add(new Shell("wsl", "WSL", wsl.toString(), List.of(), "posix"));
    } else {
      Set<String> seen = new LinkedHashSet<>();
      for (String p : new String[]{System.getenv("SHELL"), "/bin/zsh", "/bin/bash", "/opt/homebrew/bin/fish"}) {
        if (p != null && Files.exists(Path.of(p)) && seen.add(p)) {
          String name = Path.of(p).getFileName().toString();
          shells.add(new Shell(name, name, p, List.of("-l"), "posix"));
        }
      }
    }
    return cache = shells;
  }

  public static Shell find(String id) {
    List<Shell> all = detect();
    return all.stream().filter(s -> s.id().equals(id)).findFirst().orElse(all.isEmpty() ? null : all.get(0));
  }

  private static String env(String name, String fallback) {
    String v = System.getenv(name);
    return v == null || v.isEmpty() ? fallback : v;
  }

  private static java.util.Optional<String> first(Path... paths) {
    return Stream.of(paths).filter(Files::exists).map(Path::toString).findFirst();
  }

  // Ce que Younesh sait de Claude au lancement d'une discussion locale (Reprise.claude) : les réglages du hook
  // (null : pas de hook, comme dans WSL), le dernier id connu et si sa conversation existe sur le disque.
  public record Claude(String hook, String id, boolean exists) {
  }

  // Commande lancée à l'ouverture : claude (repris si déjà démarré) ou la commande de démarrage.
  public static String startupCommand(Store.Session s, Shell shell) {
    return startupCommand(s, shell, new Claude(null, s.claudeId, false));
  }

  // Avec le hook, la reprise ne dépend plus que du transcript : sans lui, --resume afficherait « No conversation
  // found » puis une discussion vide. Un terminal où Claude tournait à la fermeture de Younesh le relance.
  public static String startupCommand(Store.Session s, Shell shell, Claude c) {
    String settings = c.hook() == null ? "" : " --settings " + quote(shell, c.hook());
    if ("claude".equals(s.kind)) {
      String extra = s.claudeArgs == null || s.claudeArgs.isBlank() ? "" : " " + s.claudeArgs.trim();
      String fresh = "claude" + settings + " --session-id " + c.id() + extra;
      if (!(c.hook() == null ? s.claudeStarted : c.exists())) return fresh;
      String resume = "claude" + settings + " --resume " + c.id() + extra;
      if (!"powershell".equals(shell.family())) return resume + " || " + fresh;
      // Avec le hook, claude est la fonction de Younesh : $? dirait si la fonction a marché, pas claude.
      return resume + (c.hook() == null ? "; if (-not $?) { " : "; if ($LASTEXITCODE -ne 0) { ") + fresh + " }";
    }
    if (resumesInShell(s, c)) return "claude" + settings + " --resume " + c.id();
    return s.command == null || s.command.isBlank() ? null : s.command.trim();
  }

  // Terminal où Claude tournait quand Younesh s'est fermé, et dont la conversation existe : Claude y est relancé,
  // avant la commande de démarrage éventuelle (elle reviendra au lancement suivant).
  public static boolean resumesInShell(Store.Session s, Claude c) {
    return "shell".equals(s.kind) && s.claudeLive && c.hook() != null && c.id() != null && c.exists();
  }

  // Un chemin dans une commande, à la façon de chaque shell. Pas de guillemets doubles pour PowerShell et bash :
  // pty4j entoure de " un argument qui contient un espace, sans échapper ceux qu'il contient déjà.
  // PowerShell prend aussi les apostrophes typographiques pour des apostrophes : elles sont doublées.
  static String quote(Shell shell, String path) {
    if ("powershell".equals(shell.family())) return "'" + path.replaceAll("(['‘’‚‛])", "$1$1") + "'";
    if ("cmd".equals(shell.family())) return "\"" + path + "\"";
    return posixQuote(path);
  }

  static String posixQuote(String s) {
    return "'" + s.replace("'", "'\\''") + "'";
  }

  public static List<String> commandLine(Shell shell, String cmd) {
    return line(shell, cmd, false, null);
  }

  // Intégration de shell, comme VS Code : après le profil de l'utilisateur, une fonction claude ajoute --settings
  // (le hook qui note l'id de la conversation), sauf si la commande en a déjà un.
  // Get-Command trouve claude.exe (installation native) comme claude.cmd ou claude.ps1 (npm). Une entrée pipée
  // (Get-Content f | claude -p …) est transmise ; sans elle, jamais de $input : claude interactif perdrait son terminal.
  static final String PS_CLAUDE = "function global:claude { $c = Get-Command claude -CommandType Application,ExternalScript -ErrorAction SilentlyContinue | Select-Object -First 1; "
    + "if (-not $c) { Write-Error 'claude introuvable'; return }; "
    + "if ($args -contains '--settings' -or -not $env:YOUNESH_CLAUDE_SETTINGS) { "
    + "if ($MyInvocation.ExpectingInput) { $input | & $c.Source @args } else { & $c.Source @args } } "
    + "else { if ($MyInvocation.ExpectingInput) { $input | & $c.Source --settings $env:YOUNESH_CLAUDE_SETTINGS @args } "
    + "else { & $c.Source --settings $env:YOUNESH_CLAUDE_SETTINGS @args } } }";
  // Une macro doskey ne vaut que pour ce qui est tapé en début de ligne, et ne se rappelle pas elle-même.
  // Pas de .cmd relais : Ctrl+C y ferait demander « Terminer le programme de commandes (O/N) ? ».
  static final String CMD_CLAUDE = "doskey claude=claude --settings \"%YOUNESH_CLAUDE_SETTINGS%\" $*";
  // zsh et bash (fichiers écrits par Reprise.install). « function » : un alias claude de l'utilisateur ne change
  // pas la définition, et s'applique ensuite par-dessus la fonction.
  static final String POSIX_CLAUDE = "function claude { case \" $* \" in *\" --settings \"*) command claude \"$@\";; "
    + "*) if [ -n \"$YOUNESH_CLAUDE_SETTINGS\" ]; then command claude --settings \"$YOUNESH_CLAUDE_SETTINGS\" \"$@\"; else command claude \"$@\"; fi;; esac; }";

  static boolean isBash(Shell shell) {
    return !"wsl".equals(shell.id()) && "bash".equals(program(shell));
  }

  static boolean isZsh(Shell shell) {
    return "zsh".equals(program(shell));
  }

  private static String program(Shell shell) {
    String name = shell.path().replaceAll(".*[\\\\/]", "").toLowerCase();
    return name.endsWith(".exe") ? name.substring(0, name.length() - 4) : name;
  }

  // La ligne complète d'un shell : annonce du dossier (PowerShell), fonction claude quand data (le dossier de
  // Younesh) est donné, puis la commande de démarrage. fish, WSL et les autres restent comme avant.
  static List<String> line(Shell shell, String cmd, boolean announce, Path data) {
    boolean hooked = data != null && !"wsl".equals(shell.id());
    List<String> line = new ArrayList<>();
    line.add(shell.path());
    if ("powershell".equals(shell.family())) {
      line.addAll(shell.args());
      List<String> parts = new ArrayList<>();
      if (hooked) parts.add(PS_CLAUDE);
      if (announce) parts.add(PS_ANNOUNCE_CWD);
      if (cmd != null) parts.add(cmd);
      if (!parts.isEmpty()) line.addAll(List.of("-NoExit", "-Command", String.join("; ", parts)));
    } else if ("cmd".equals(shell.family())) {
      List<String> parts = new ArrayList<>();
      if (hooked) parts.add(CMD_CLAUDE);
      if (cmd != null) parts.add(cmd);
      if (!parts.isEmpty()) line.addAll(List.of("/K", String.join(" & ", parts)));
    } else if ("wsl".equals(shell.id())) {
      if (cmd != null) line.addAll(List.of("-e", "bash", "-lic", cmd + "; exec bash -li"));
    } else {
      // bash ne lit --rcfile qu'en shell non-login : le fichier généré lit lui-même /etc/profile et
      // ~/.bash_profile quand le shell devait être de login (-l, --login).
      List<String> args = shell.args(), argv = args;
      boolean login = args.contains("-l") || args.contains("--login");
      if (hooked && isBash(shell) && Reprise.bashReady(data, login)) {
        String rc = Reprise.bashrc(data, login).toString();
        boolean gitBash = shell.path().contains("\\");
        if (gitBash) rc = rc.replace('\\', '/');   // chemin à la façon de MSYS
        args = List.of("--rcfile", rc, "-i");
        // Git Bash lancé par un programme Windows prend une apostrophe nue pour un guillemet, et pty4j ne met
        // entre " que les arguments avec espace : le chemin y est toujours mis (pty4j garde un argument qui commence par ").
        argv = gitBash ? List.of("--rcfile", "\"" + rc + "\"", "-i") : args;
      }
      line.addAll(argv);
      if (cmd != null) {
        // Le shell relancé par exec n'hérite pas de la fonction : il relit le même --rcfile, ou le ZDOTDIR de Younesh.
        StringBuilder relaunch = new StringBuilder();
        if (hooked && isZsh(shell) && Reprise.zshReady(data)) relaunch.append("export ZDOTDIR=").append(posixQuote(Reprise.zshDir(data).toString())).append("; ");
        relaunch.append("exec '").append(shell.path()).append("'");
        for (String a : args) relaunch.append(' ').append(a.startsWith("-") ? a : posixQuote(a));
        line.addAll(List.of("-i", "-c", cmd + "; " + relaunch));
      }
    }
    return line;
  }

  // À chaque invite, le shell annonce son dossier (OSC 9;9), ce que PowerShell, cmd et Git Bash ne font pas seuls.
  // Hors de Windows, Younesh lit le dossier sur le processus du shell ; le zsh de Younesh l'annonce aussi (Reprise).
  private static final String PS_ANNOUNCE_CWD = "$global:__younesh_prompt=$function:prompt;function global:prompt{try{if($PWD.Provider.Name -eq 'FileSystem'){[Console]::Write(('{0}]9;9;{1}{0}\\' -f [char]27,$PWD.ProviderPath))}}catch{};& $global:__younesh_prompt}";

  public static List<String> announcingLine(Shell shell) {
    return line(shell, null, true, null);
  }

  public static java.util.Map<String, String> announcingEnv(Shell shell) {
    if ("cmd".equals(shell.family())) return java.util.Map.of("PROMPT", "$e]9;9;$P$e\\$P$G");
    if ("gitbash".equals(shell.id())) return java.util.Map.of("PROMPT_COMMAND", "printf '\\033]9;9;%s\\033\\\\' \"$(pwd -W)\"");
    return java.util.Map.of();
  }

  private static final Pattern GITDIR = Pattern.compile("gitdir:\\s*(.+)");
  private static final Pattern REF = Pattern.compile("^ref: refs/heads/(.+)$");

  // Branche git lue directement dans .git/HEAD : pas de processus git lancé.
  public static String gitBranch(String dir) {
    if (dir == null || dir.isEmpty()) return null;
    Path d = Path.of(dir).toAbsolutePath();
    for (int i = 0; d != null && i < 40; i++, d = d.getParent()) {
      Path dotGit = d.resolve(".git");
      try {
        Path gitDir = dotGit;
        if (Files.isRegularFile(dotGit)) {
          Matcher m = GITDIR.matcher(Files.readString(dotGit));
          if (!m.find()) return null;
          gitDir = d.resolve(m.group(1).trim());
        } else if (!Files.isDirectory(dotGit)) {
          continue;
        }
        String head = Files.readString(gitDir.resolve("HEAD")).trim();
        Matcher ref = REF.matcher(head);
        return ref.find() ? ref.group(1) : head.substring(0, Math.min(7, head.length()));
      } catch (IOException | RuntimeException ignored) {
      }
    }
    return null;
  }
}

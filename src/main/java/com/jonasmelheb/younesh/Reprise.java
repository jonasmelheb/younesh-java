package com.jonasmelheb.younesh;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// Reprise des conversations Claude au redémarrage. Après /clear, /resume ou un claude relancé à la main, Claude Code
// change d'id : un hook SessionStart, donné par --settings pour ce lancement seulement, écrit le dernier id de chaque
// discussion dans claude-ids/<discussion>. Les shells de Younesh définissent une fonction claude qui ajoute ce
// --settings (voir Shells.line), sans toucher aux fichiers de l'utilisateur. Le contenu des transcripts n'est
// jamais lu : leur format est interne à Claude Code, seul leur nom compte.
final class Reprise {
  static final String ID_FILE = "YOUNESH_ID_FILE", SETTINGS = "YOUNESH_CLAUDE_SETTINGS";
  static final String ZDOTDIR = "YOUNESH_ZDOTDIR", USER_ZDOTDIR = "YOUNESH_USER_ZDOTDIR";
  // Posées par Younesh pour ses terminaux : un Younesh lancé depuis l'un d'eux ne doit pas en hériter.
  static final List<String> ENV = List.of(ID_FILE, SETTINGS, ZDOTDIR, USER_ZDOTDIR);

  private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
  private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

  // Le hook ne doit rien écrire, ni sur stdout (ajouté au contexte de Claude) ni sur stderr.
  static final String SH_HOOK = "exec >/dev/null 2>&1; in=$(cat); "
    + "id=$(printf '%s' \"$in\" | sed -n 's/.*\"session_id\" *: *\"\\([0-9a-fA-F-]*\\)\".*/\\1/p' | head -1); "
    + "[ ${#id} -eq 36 ] && [ -n \"$YOUNESH_ID_FILE\" ] && printf '%s' \"$id\" > \"$YOUNESH_ID_FILE\"; exit 0";
  // $ProgressPreference : sinon le premier chargement d'un module peut écrire « #< CLIXML » sur stderr.
  static final String PS_HOOK = "$ProgressPreference = 'SilentlyContinue'; try { $j = [Console]::In.ReadToEnd() | ConvertFrom-Json; "
    + "if ($env:YOUNESH_ID_FILE -and $j.session_id -match '^[0-9a-fA-F-]{36}$') { [IO.File]::WriteAllText($env:YOUNESH_ID_FILE, $j.session_id) } } catch { }; exit 0";

  static boolean isUuid(String s) {
    return s != null && UUID.matcher(s).matches();
  }

  static Path ids(Path data) {
    return data.resolve("claude-ids");
  }

  static Path idFile(Path data, String sessionId) {
    return ids(data).resolve(sessionId);
  }

  static Path hook(Path data) {
    return data.resolve("claude-hook.json");
  }

  static Path zshDir(Path data) {
    return data.resolve("shell").resolve("zsh");
  }

  static Path bashrc(Path data, boolean login) {
    return data.resolve("shell").resolve(login ? "bash-login" : "bashrc");
  }

  // Le hook en forme exec (commande et arguments, sans shell autour). Sous Windows, powershell est le chemin complet.
  static String hookJson(String command, List<String> args) {
    Map<String, Object> hook = new java.util.LinkedHashMap<>();
    hook.put("type", "command");
    hook.put("command", command);
    hook.put("args", args);
    return GSON.toJson(Map.of("hooks", Map.of("SessionStart", List.of(Map.of("hooks", List.of(hook))))));
  }

  static String hookJson(boolean win) {
    if (!win) return hookJson("/bin/sh", List.of("-c", SH_HOOK));
    String sys = System.getenv("SystemRoot");
    String ps = Path.of(sys == null || sys.isEmpty() ? "C:\\Windows" : sys, "System32", "WindowsPowerShell", "v1.0", "powershell.exe").toString();
    return hookJson(ps, List.of("-NoProfile", "-NonInteractive", "-Command", PS_HOOK));
  }

  // Au démarrage de Younesh : le hook et l'intégration des shells, réécrits à chaque fois (chemins à jour).
  static void install(Path data) {
    try {
      Files.createDirectories(ids(data));
      write(hook(data), hookJson(Shells.WIN));
      Path zsh = zshDir(data);
      Files.createDirectories(zsh);
      write(zsh.resolve(".zshenv"), ZSHENV);
      write(zsh.resolve(".zprofile"), zshStage(".zprofile", ""));
      write(zsh.resolve(".zshrc"), zshStage(".zshrc", Shells.POSIX_CLAUDE + "\n" + ZSH_PROMPT + "\n[[ -o login ]] || __younesh_restore\n"));
      write(zsh.resolve(".zlogin"), zshStage(".zlogin", "__younesh_restore\n"));
      write(bashrc(data, false), bash(false));
      write(bashrc(data, true), bash(true));
    } catch (IOException | RuntimeException ignored) {
    }
  }

  // Les fichiers écrits par install sont bien là : sinon (dossier en lecture seule, disque plein…), un ZDOTDIR ou un
  // --rcfile qui n'existe pas ferait perdre à zsh ou à bash le profil de l'utilisateur. Le shell reste alors comme avant.
  static boolean zshReady(Path data) {
    return Stream.of(".zshenv", ".zprofile", ".zshrc", ".zlogin").allMatch(f -> Files.isRegularFile(zshDir(data).resolve(f)));
  }

  static boolean bashReady(Path data, boolean login) {
    return Files.isRegularFile(bashrc(data, login));
  }

  private static void write(Path file, String text) throws IOException {
    Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
    Files.writeString(tmp, text, StandardCharsets.UTF_8);
    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }

  // zsh lit ses fichiers dans $ZDOTDIR : celui de Younesh pendant le démarrage, qui charge à chaque étape le fichier
  // de l'utilisateur dans son propre ZDOTDIR (ou $HOME), puis le lui rend à la fin. C'est la technique de VS Code.
  // Un zsh qui n'est ni interactif ni de login (un script) le récupère tout de suite.
  static final String ZSHENV = """
    # Younesh : intégration de shell. Ce fichier est réécrit à chaque démarrage de Younesh.
    __younesh_restore() {
      if [[ -n ${YOUNESH_USER_ZDOTDIR+x} || $__younesh_user != $HOME ]]; then ZDOTDIR=$__younesh_user; else unset ZDOTDIR; fi
      unset __younesh_user
      unfunction __younesh_restore
    }
    __younesh_user=${YOUNESH_USER_ZDOTDIR:-$HOME}
    ZDOTDIR=$__younesh_user
    [[ -f $ZDOTDIR/.zshenv ]] && . $ZDOTDIR/.zshenv
    __younesh_user=$ZDOTDIR
    ZDOTDIR=$YOUNESH_ZDOTDIR
    [[ -o interactive || -o login ]] || __younesh_restore
    """;

  // À chaque invite, zsh annonce son dossier (OSC 9;9) comme PowerShell : Younesh sait aussi que Claude ne tourne plus.
  static final String ZSH_PROMPT = "__younesh_prompt() { printf '\\e]9;9;%s\\e\\\\' \"$PWD\"; }; precmd_functions+=(__younesh_prompt)";

  // Les fichiers du système (/etc/zshrc d'Apple) sont lus pendant que ZDOTDIR est celui de Younesh, et posent
  // HISTFILE=${ZDOTDIR:-$HOME}/.zsh_history : l'historique reprend sa place chez l'utilisateur.
  static String zshStage(String file, String after) {
    return "# Younesh : intégration de shell. Ce fichier est réécrit à chaque démarrage de Younesh.\n"
      + "ZDOTDIR=$__younesh_user\n"
      + "[[ $HISTFILE == \"$YOUNESH_ZDOTDIR/.zsh_history\" ]] && HISTFILE=$ZDOTDIR/.zsh_history\n"
      + "[[ -f $ZDOTDIR/" + file + " ]] && . $ZDOTDIR/" + file + "\n"
      + "__younesh_user=$ZDOTDIR\n"
      + "ZDOTDIR=$YOUNESH_ZDOTDIR\n"
      + after;
  }

  // bash ne lit --rcfile qu'en shell non-login : pour un shell qui devait être de login, ce fichier lit ce qu'il
  // aurait lu (/etc/profile, puis ~/.bash_profile, ~/.bash_login ou ~/.profile), sinon ~/.bashrc.
  static String bash(boolean login) {
    String load = login
      ? "[ -r /etc/profile ] && . /etc/profile\n"
        + "if [ -r ~/.bash_profile ]; then . ~/.bash_profile; elif [ -r ~/.bash_login ]; then . ~/.bash_login; elif [ -r ~/.profile ]; then . ~/.profile; fi\n"
      : "[ -r ~/.bashrc ] && . ~/.bashrc\n";
    return "# Younesh : intégration de shell. Ce fichier est réécrit à chaque démarrage de Younesh.\n" + load + Shells.POSIX_CLAUDE + "\n";
  }

  // Le dernier id noté par le hook pour cette discussion, s'il est valide.
  static String readId(Path data, String sessionId) {
    if (sessionId == null || !isUuid(sessionId)) return null;
    try {
      String id = Files.readString(idFile(data, sessionId), StandardCharsets.UTF_8).trim();
      return isUuid(id) ? id : null;
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  // Une conversation existe quand <config>/projects/*/<id>.jsonl existe, <config> étant $CLAUDE_CONFIG_DIR ou ~/.claude.
  static boolean transcript(Map<String, String> env, String id) {
    if (!isUuid(id)) return false;
    String config = Pty.get(env, "CLAUDE_CONFIG_DIR");
    Path projects = (config == null || config.isBlank() ? Path.of(System.getProperty("user.home"), ".claude") : Path.of(config)).resolve("projects");
    try (Stream<Path> dirs = Files.list(projects)) {
      return dirs.anyMatch(d -> Files.isRegularFile(d.resolve(id + ".jsonl")));
    } catch (IOException | RuntimeException e) {
      return false;
    }
  }

  // Ce que Younesh sait de Claude au lancement : pour une discussion claude, l'id noté par le hook remplace claudeId
  // (s.claudeId est alors modifié, à enregistrer) ; pour un terminal, c'est le seul id connu.
  static Shells.Claude claude(Path data, Store.Session s, Map<String, String> env) {
    String id = readId(data, s.id);
    if ("claude".equals(s.kind)) {
      if (id != null) s.claudeId = id;
      else if (!isUuid(s.claudeId)) s.claudeId = Store.uid();
      id = s.claudeId;
    }
    return new Shells.Claude(hook(data).toString(), id, id != null && transcript(env, id));
  }

  // Discussions qui reçoivent le hook : locales, claude ou terminal. Ni SSH, ni sandbox (elles reprennent déjà
  // avec --continue), ni discussion d'aide, ni WSL, où claude est celui d'une autre machine.
  static boolean hooked(Store.Session s, Shells.Shell shell) {
    return shell != null && s.ssh == null && s.sbx == null && s.helper == null
      && ("claude".equals(s.kind) || "shell".equals(s.kind)) && !"wsl".equals(shell.id());
  }

  // Variables du pty : où écrire l'id, où sont les réglages du hook ; pour zsh, le ZDOTDIR de Younesh.
  static Map<String, String> env(Path data, Store.Session s, Shells.Shell shell, Map<String, String> parent) {
    Map<String, String> env = new HashMap<>();
    env.put(ID_FILE, idFile(data, s.id).toString());
    env.put(SETTINGS, hook(data).toString());
    if (Shells.isZsh(shell) && zshReady(data)) {
      String zsh = zshDir(data).toString(), user = Pty.get(parent, "ZDOTDIR");
      env.put("ZDOTDIR", zsh);
      env.put(ZDOTDIR, zsh);
      if (user != null && !user.isEmpty() && !user.equals(zsh)) env.put(USER_ZDOTDIR, user);
    }
    return env;
  }

  // Discussion supprimée pour de bon : son id n'a plus à être gardé.
  static void forget(Path data, String sessionId) {
    if (sessionId == null || !isUuid(sessionId)) return;
    try {
      Files.deleteIfExists(idFile(data, sessionId));
    } catch (IOException | RuntimeException ignored) {
    }
  }

  // Au démarrage : oublie les ids des discussions qui n'existent plus (ni ouvertes, ni fermées à rouvrir).
  static void prune(Path data, Collection<String> keep) {
    try (Stream<Path> files = Files.list(ids(data))) {
      files.filter(f -> !keep.contains(f.getFileName().toString())).forEach(f -> {
        try {
          Files.deleteIfExists(f);
        } catch (IOException ignored) {
        }
      });
    } catch (IOException | RuntimeException ignored) {
    }
  }
}

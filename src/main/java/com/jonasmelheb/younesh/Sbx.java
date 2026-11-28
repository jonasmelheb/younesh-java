package com.jonasmelheb.younesh;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import com.formdev.flatlaf.util.SystemFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// Sandbox sbx (renderer/sbx.js), en trois couches pour qu'une nouvelle version de sbx ne touche que « cli » :
//  - cli : les commandes sbx elles-mêmes (créer, ouvrir, exécuter, supprimer) ;
//  - setup : la préparation du poste, une fois par PC ;
//  - installs : ce qu'on installe dans une sandbox, choisi projet par projet.
// La configuration vit dans les réglages locaux, jamais dans le dépôt, et s'importe ou s'exporte en JSON.
// Variables : {projet}, {dossier}, {script} (exec) et {secret:NOM}, demandé au lancement et jamais enregistré.
final class Sbx {
  private Sbx() {
  }

  static final class Config {
    String format = "younesh-sbx";
    int version = 1;
    Cli cli = new Cli();
    List<Step> setup = new ArrayList<>();
    List<Install> installs = new ArrayList<>();
  }

  static final class Cli {
    String create, open, exec, remove;
  }

  static final class Step {
    String id, label, cmd;
  }

  static final class Install {
    String id, label, script;
  }

  record Existing(String name, String status, String workspace) {
  }

  private static final String DEFAULT = """
    {
      "format": "younesh-sbx",
      "version": 1,
      "cli": {
        "create": "sbx run --name={projet} --clone claude .",
        "open": "sbx run --name={projet}",
        "exec": "sbx exec -it {projet} bash -lc \\"{script}\\"",
        "remove": "sbx rm {projet}"
      },
      "setup": [
        { "id": "version", "label": "Vérifier la version de sbx", "cmd": "sbx version" },
        { "id": "login", "label": "Se connecter à Docker", "cmd": "sbx login" },
        { "id": "network", "label": "Initialiser le réseau (choisir le mode)", "cmd": "sbx" }
      ],
      "installs": [
        { "id": "claude-update", "label": "Mettre à jour Claude", "script": "claude update" },
        { "id": "tz", "label": "Fuseau horaire Europe/Paris", "script": "echo 'export TZ=Europe/Paris' >> /etc/sandbox-persistent.sh" }
      ]
    }""";

  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

  static Config defaults() {
    return GSON.fromJson(DEFAULT, Config.class);
  }

  static Config config(Store.Settings st) {
    Config cfg = st.sbx != null ? st.sbx : defaults();
    // « sbx run <nom> » est déprécié depuis sbx 0.33 : les configurations enregistrées ou importées passent à --name.
    if (cfg.cli != null && cfg.cli.open != null && cfg.cli.open.trim().equals("sbx run {projet}")) cfg.cli.open = "sbx run --name={projet}";
    return cfg;
  }

  static String slug(String name) {
    String s = Normalizer.normalize(name == null ? "" : name.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
      .replaceAll("\\p{M}", "").replaceAll("[^a-z0-9-]+", "-").replaceAll("^-+|-+$", "");
    return s.isEmpty() ? "projet" : s;
  }

  private static final Pattern VAR = Pattern.compile("\\{(\\w+)\\}");
  private static final Pattern SECRET = Pattern.compile("\\{secret:(\\w+)\\}");

  static String fill(String tpl, Map<String, String> vars) {
    Matcher m = VAR.matcher(tpl);
    StringBuilder out = new StringBuilder();
    while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(vars.getOrDefault(m.group(1), m.group())));
    m.appendTail(out);
    return out.toString();
  }

  // Image de la sandbox d'une discussion, pour la barre du haut : null si ce n'est pas une sandbox.
  // sbx ne la donne pas (sbx ls) : seule celle retenue à la création est connue.
  static String image(Store.Session s) {
    if (s.sbx == null) return null;
    if (s.sbx.image == null) s.sbx.image = recordedImage(s.sbx.projet);
    if (s.sbx.image == null) return "non enregistrée";
    return s.sbx.image.isEmpty() ? "par défaut" : s.sbx.image;
  }

  // sbx garde la description de chaque sandbox dans …\DockerSandboxes\sandboxes\state\sandboxd\runtimes\<nom>.json :
  // « Spec.Template » est l'image. Seul ce champ est lu. null si le fichier est absent ou illisible.
  private static String recordedImage(String projet) {
    String local = System.getenv("LOCALAPPDATA");
    if (local == null || projet == null || !projet.matches("[\\w.-]+")) return null;
    Path file = Path.of(local, "DockerSandboxes", "sandboxes", "state", "sandboxd", "runtimes", projet + ".json");
    try {
      JsonObject spec = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("Spec");
      JsonElement template = spec == null ? null : spec.get("Template");
      return template == null || template.isJsonNull() ? "" : template.getAsString();
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  private static String imageOf(String create) {
    Matcher m = Pattern.compile("\\s--template=(\\S+)").matcher(create);
    return m.find() ? m.group(1) : "";
  }

  private static String createWithImage(String create, String image) {
    String bare = create.replaceFirst("\\s+--template=\\S+", "");
    return image.isEmpty() ? bare : bare.replaceFirst("^\\s*\\S+\\s+\\S+", "$0 --template=" + Matcher.quoteReplacement(image));
  }

  static String startup(Config cfg, Store.Session s, Shells.Shell shell) {
    Map<String, String> vars = Map.of("projet", s.sbx.projet, "dossier", "\"" + s.cwd + "\"");
    if (!s.sbx.created) {
      String create = s.sbx.image == null ? cfg.cli.create : createWithImage(cfg.cli.create, s.sbx.image);
      // --clone copie un dépôt git : sans dépôt dans le dossier, la création échoue. On l'enlève.
      if (!Files.exists(Path.of(s.cwd, ".git"))) create = create.replaceAll("\\s--clone\\b", "");
      return fill(create, vars);
    }
    String open = fill(cfg.cli.open, vars);
    if (open.contains(" -- ") || !cfg.cli.create.matches(".*\\bclaude\\b.*")) return open;
    // Sans message envoyé, pas de conversation : --continue échoue et la relance de secours reste bloquée (écran noir).
    if (Boolean.FALSE.equals(s.sbx.talked)) return open;
    // Reprend la dernière conversation de la sandbox ; s'il n'y en a pas encore, Claude démarre normalement.
    String resume = open + " -- --continue";
    return "powershell".equals(shell.family()) ? resume + "; if (-not $?) { " + open + " }" : resume + " || " + open;
  }

  // Les étapes d'installation partent en un seul « exec ». Le script est encodé en base64 pour
  // traverser PowerShell, cmd ou bash sans souci de guillemets ni de « $ », puis lancé depuis un
  // fichier pour garder le clavier (sudo, questions éventuelles).
  private static final String INSTALL_DONE = "==> Installation terminée.";

  // La commande s'exécute déjà dans la sandbox, où sbx n'existe pas. Celle copiée depuis une doc arrive souvent
  // emballée (« sbx exec -it nom bash -lc '…' ») : seul l'intérieur est gardé, aussi pour celles déjà enregistrées.
  private static final java.util.regex.Pattern SBX_IN_SHELL = java.util.regex.Pattern.compile("^\\s*sbx\\s+exec\\s+(?:-\\S+\\s+)*\\S+\\s+(?:bash|sh)\\s+-l?c\\s+(['\"])(.*)\\1\\s*$");

  static String innerScript(String script) {
    List<String> out = new ArrayList<>();
    for (String line : script.split("\n", -1)) {
      java.util.regex.Matcher m = SBX_IN_SHELL.matcher(line);
      out.add(m.matches() ? m.group(2) : line.replaceFirst("^\\s*sbx\\s+exec\\s+(?:-\\S+\\s+)*\\S+\\s+", ""));
    }
    return String.join("\n", out);
  }

  static String installCommand(Config cfg, String projet, List<Install> items) {
    List<String> lines = new ArrayList<>(List.of("set -e"));
    for (Install it : items) {
      lines.add("echo; echo \"==> " + it.label.replace("\"", "") + "\"");
      lines.add(innerScript(it.script));
    }
    lines.add("echo; echo \"" + INSTALL_DONE + " Relance Claude : clic droit sur la sandbox, Rouvrir Claude.\"");
    String b64 = Base64.getEncoder().encodeToString(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
    String script = "echo " + b64 + " | base64 -d > /tmp/younesh-install.sh && bash /tmp/younesh-install.sh";
    return fill(cfg.cli.exec, Map.of("projet", projet, "script", script));
  }

  // Sandboxes déjà créées. « sbx ls --json » renvoie une liste ; les anciennes versions l'emballent dans { sandboxes }.
  static List<Existing> list() throws IOException {
    Map<String, String> env = Pty.freshEnv();
    ProcessBuilder pb = new ProcessBuilder(Pty.which(env, "sbx"), "ls", "--json");
    pb.environment().clear();
    pb.environment().putAll(env);
    Process p;
    try {
      p = pb.start();
    } catch (IOException e) {
      throw new IOException("sbx est introuvable sur ce PC : installe-le avec « Préparer le poste ».");
    }
    CompletableFuture<String> out = CompletableFuture.supplyAsync(() -> read(p.getInputStream()));
    CompletableFuture<String> err = CompletableFuture.supplyAsync(() -> read(p.getErrorStream()));
    try {
      if (!p.waitFor(30, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        throw new IOException("sbx ne répond pas.");
      }
    } catch (InterruptedException e) {
      throw new IOException("Recherche interrompue.");
    }
    if (p.exitValue() != 0) {
      String msg = err.join().trim();
      throw new IOException(msg.isEmpty() ? "sbx ls a échoué (code " + p.exitValue() + ")." : msg);
    }
    try {
      JsonElement data = JsonParser.parseString(out.join());
      JsonElement items = data.isJsonObject() ? data.getAsJsonObject().get("sandboxes") : data;
      List<Existing> found = new ArrayList<>();
      if (items != null && items.isJsonArray()) {
        for (JsonElement el : items.getAsJsonArray()) {
          if (!el.isJsonObject()) continue;
          JsonObject o = el.getAsJsonObject();
          String name = string(o.get("name"));
          if (name.isEmpty()) continue;
          JsonElement ws = o.get("workspaces");
          String workspace = ws != null && ws.isJsonArray() && !ws.getAsJsonArray().isEmpty() ? string(ws.getAsJsonArray().get(0)) : string(o.get("workspace"));
          found.add(new Existing(name, string(o.get("status")), workspace.replaceAll(":ro$", "")));
        }
      }
      return found;
    } catch (JsonParseException | IllegalStateException e) {
      throw new IOException("Réponse de « sbx ls » illisible.");
    }
  }

  private static String read(InputStream in) {
    try (in) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      return "";
    }
  }

  private static String string(JsonElement e) {
    return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : "";
  }

  // ---------- Actions ----------

  static void create(Younesh app, String projet, String dir, String folderId, List<Install> items, String image) {
    Store.Session s = new Store.Session();
    s.kind = "sandbox";
    s.name = projet;
    s.cwd = dir;
    s.folderId = folderId;
    s.sbx = new Store.SbxRef(projet, false);
    s.sbx.image = image;
    s.sbx.talked = false;
    app.createSession(s);
    if (!items.isEmpty()) {
      Store.Session h = helper(app, "Installation · " + projet, dir, folderId, installCommand(config(app.store.settings), projet, items), false);
      app.placeAfter(h, s);
      app.activate(s);
      runWhenReady(app, projet, h);
      app.toast("Sandbox « " + projet + " » : connecte-toi dans Claude (/login). Les commandes se lanceront seules dans « Installation · " + projet + " » dès que la sandbox tourne.", 15000);
    } else {
      app.toast("Sandbox « " + projet + " » : connecte-toi dans Claude avec /login la première fois.", 9000);
    }
  }

  // Les discussions d'installation en cours : id de la discussion → sandbox et fin de la sortie reçue.
  private static final class Watch {
    final String projet;
    String tail = "";

    Watch(String projet) {
      this.projet = projet;
    }
  }

  private static final Map<String, Watch> INSTALLING = new java.util.concurrent.ConcurrentHashMap<>();
  private static final int READY_TRIES = 200;

  // La commande est déjà tapée dans la discussion d'installation : on la valide dès que « sbx ls » montre
  // la sandbox en marche. Après 10 minutes sans la voir, on rend la main : Entrée la lance toujours.
  static void runWhenReady(Younesh app, String projet, Store.Session helper) {
    INSTALLING.put(helper.id, new Watch(projet));
    Thread t = new Thread(() -> {
      for (int i = 0; i < READY_TRIES; i++) {
        boolean up = false;
        try {
          up = list().stream().anyMatch(x -> x.name().equals(projet) && x.status().toLowerCase(Locale.ROOT).startsWith("running"));
        } catch (IOException ignored) {
        }
        boolean ready = up && app.running(helper) && helper.prefill == null;
        try {
          Thread.sleep(ready ? 2000 : 3000);
        } catch (InterruptedException e) {
          return;
        }
        if (ready) {
          SwingUtilities.invokeLater(() -> app.type(helper, "\r"));
          return;
        }
      }
      INSTALLING.remove(helper.id);
      SwingUtilities.invokeLater(() -> app.toast("La sandbox « " + projet + " » n'a pas démarré. Quand elle tourne, va dans « Installation · " + projet + " » et appuie sur Entrée.", 30000));
    }, "younesh-sbx-ready");
    t.setDaemon(true);
    t.start();
  }

  // Claude doit être rouvert pour voir ce qu'on vient d'installer. On le propose sans le faire : un /login peut être en cours.
  static void watchInstall(Younesh app, Store.Session s, char[] buf, int off, int len) {
    Watch w = INSTALLING.get(s.id);
    if (w == null) return;
    String tail = w.tail + new String(buf, off, len);
    w.tail = tail.substring(Math.max(0, tail.length() - 200));
    if (!w.tail.contains(INSTALL_DONE) || INSTALLING.remove(s.id) == null) return;
    SwingUtilities.invokeLater(() -> {
      Store.Session sandbox = app.store.sessions.stream().filter(x -> x.sbx != null && w.projet.equals(x.sbx.projet)).findFirst().orElse(null);
      if (sandbox == null) app.toast("Installation terminée dans « " + w.projet + " ».", 15000);
      else app.toast("Installation terminée dans « " + w.projet + " ».", 120000, "Rouvrir Claude", () -> app.restart(sandbox));
    });
  }

  // Rouvre dans Younesh une sandbox créée ailleurs (autre terminal, tableau de bord sbx) ou dont la discussion a été fermée.
  static void openExisting(Younesh app, Existing x, String folderId) {
    Store.Session known = app.store.sessions.stream().filter(s -> s.sbx != null && x.name().equals(s.sbx.projet)).findFirst().orElse(null);
    if (known != null) {
      app.wake(known);
      return;
    }
    Store.Session active = app.store.session(app.store.activeId);
    Store.Session s = new Store.Session();
    s.kind = "sandbox";
    s.name = x.name();
    s.cwd = !x.workspace().isEmpty() && Files.isDirectory(Path.of(x.workspace())) ? x.workspace() : System.getProperty("user.home");
    s.folderId = folderId != null ? folderId : active != null ? active.folderId : null;
    s.sbx = new Store.SbxRef(x.name(), true);
    app.createSession(s);
  }

  // Discussion d'appoint (préparation du poste, installation…) : réutilisée si elle existe déjà.
  // La commande est tapée sans Entrée quand il faut attendre que la sandbox soit prête.
  static Store.Session helper(Younesh app, String name, String cwd, String folderId, String text, boolean enter) {
    return helper(app, name, cwd, folderId, text, enter, Map.of(), false);
  }

  // secrets : { NOM: valeur } des {secret:NOM} de text. Le shell est (re)lancé avec ces variables, et la commande
  // tapée ne contient que leur nom : la valeur n'est jamais affichée, ni gardée dans l'historique du shell.
  // fresh : relance aussi le shell sans secret, pour qu'il relise le Path (un programme vient d'être installé).
  // Un shell lancé avec des secrets les garde si Ctrl+C a empêché leur effacement : il est relancé à neuf ensuite.
  static Store.Session helper(Younesh app, String name, String cwd, String folderId, String text, boolean enter, Map<String, String> secrets, boolean fresh) {
    Store.Session h = app.store.sessions.stream().filter(x -> name.equals(x.helper)).findFirst().orElse(null);
    if (h != null && app.secretShells.remove(h.id)) fresh = true;
    if (!secrets.isEmpty() || fresh) {
      boolean isNew = h == null;
      if (isNew) {
        h = new Store.Session();
        h.name = name;
        h.cwd = cwd;
        h.folderId = folderId;
        h.helper = name;
      }
      Shells.Shell shell = Shells.find(h.shell != null ? h.shell : app.store.settings.defaultShell);
      Map<String, String> env = new LinkedHashMap<>(secrets);
      if (!secrets.isEmpty() && shell != null && "wsl".equals(shell.id())) env.put("WSLENV", String.join(":", secrets.keySet().stream().map(n -> n + "/u").toList()));
      h.prefill = new Store.Prefill(secretCommand(text, shell), enter);
      if (!secrets.isEmpty()) {
        // Une commande qui attend ses secrets n'est tapée que dans le shell lancé avec eux (Younesh.start).
        h.prefill.secret = true;
        app.secretEnvs.put(h.id, env);
        app.secretShells.add(h.id);
      }
      if (isNew) app.createSession(h);
      else app.restart(h);
      app.save();
      return h;
    }
    if (h != null && app.running(h)) {
      app.activate(h);
      app.type(h, text + (enter ? "\r" : ""));
      return h;
    }
    if (h == null) {
      h = new Store.Session();
      h.name = name;
      h.cwd = cwd;
      h.folderId = folderId;
      h.helper = name;
      h.prefill = new Store.Prefill(text, enter);
      app.createSession(h);
    } else {
      h.prefill = new Store.Prefill(text, enter);
      app.wake(h);
    }
    app.save();
    return h;
  }

  static void remove(Younesh app, Store.Session s) {
    String projet = s.sbx.projet;
    if (!app.confirm("Supprimer la sandbox « " + projet + " » ?\n\nAvant, récupère les commits non poussés : git fetch sandbox-" + projet
      + "\n\nLa commande de suppression sera tapée dans une discussion, à valider avec Entrée.")) return;
    app.stop(s);
    s.sbx.removed = true;
    app.save();
    helper(app, "Commandes sbx · " + projet, s.cwd, s.folderId,
      fill(config(app.store.settings).cli.remove, Map.of("projet", projet, "dossier", "\"" + s.cwd + "\"")), false);
  }

  // ---------- Fenêtres ----------

  static void newSandbox(Younesh app, String presetFolder) {
    Store.Settings st = app.store.settings;
    Config cfg = config(st);
    Store.Session active = app.store.session(app.store.activeId);
    String home = System.getProperty("user.home");
    String cwd0 = active != null && active.cwd != null ? active.cwd : st.defaultCwd.isBlank() ? home : st.defaultCwd;
    String folder0 = presetFolder != null ? presetFolder : active != null ? active.folderId : null;

    Ui.Modal m = new Ui.Modal(app, "Nouvelle sandbox", "Créer la sandbox");
    JTextField cwd = Ui.input(cwd0, home);
    JTextField name = Ui.input(slug(Younesh.basename(cwd0)), null);
    boolean[] edited = {false};
    name.addKeyListener(new KeyAdapter() {
      @Override
      public void keyTyped(KeyEvent e) {
        edited[0] = true;
      }
    });
    onChange(cwd, () -> {
      if (!edited[0]) name.setText(slug(Younesh.basename(cwd.getText())));
    });
    JComboBox<Dialogs.Choice> folder = Dialogs.folderChoice(app, folder0);
    JTextField image = Ui.input(st.sbxImage != null ? st.sbxImage : imageOf(cfg.cli.create), null);
    Set<String> selected = new LinkedHashSet<>(st.sbxLastInstalls);
    m.field("Dossier du projet", Ui.Modal.row(cwd, Dialogs.browse(app, cwd)));
    m.field("Nom de la sandbox", name);
    m.field("Ranger dans", folder);
    m.field("Image de la sandbox (facultatif)", image);
    m.field("Installer dans la sandbox", installs(app, m, selected));
    m.field(null, links(m, app));
    m.validate = () -> !cwd.getText().isBlank();
    if (!m.open(app)) return;

    List<Install> items = config(st).installs.stream().filter(it -> selected.contains(it.id)).toList();
    st.sbxLastInstalls = new ArrayList<>(items.stream().map(it -> it.id).toList());
    st.sbxImage = image.getText().replaceAll("\\s+", "");
    create(app, slug(name.getText()), cwd.getText().trim(), Dialogs.folderOf(folder), items, st.sbxImage);
  }

  // « Préparer le poste » et « Configurer sbx » sous le formulaire, comme les liens de la version Electron.
  private static JComponent links(Ui.Modal m, Younesh app) {
    JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    p.setOpaque(false);
    Ui.Btn setup = new Ui.Btn("Préparer le poste (une fois par PC)", Ui.Kind.GHOST);
    setup.addActionListener(e -> setup(app));
    Ui.Btn config = new Ui.Btn("Configurer sbx", Ui.Kind.GHOST);
    config.addActionListener(e -> configure(app));
    p.add(setup);
    p.add(Box.createHorizontalStrut(6));
    p.add(config);
    return p;
  }

  // Les commandes enregistrées : cases à cocher, plus ajouter, modifier et supprimer sur place.
  private static JComponent installs(Younesh app, Ui.Modal m, Set<String> selected) {
    JPanel p = new JPanel();
    p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
    p.setOpaque(false);
    drawInstalls(app, m, p, selected);
    return p;
  }

  private static void drawInstalls(Younesh app, Ui.Modal m, JPanel p, Set<String> selected) {
    Runnable redraw = () -> {
      drawInstalls(app, m, p, selected);
      m.refit();
    };
    Config cfg = config(app.store.settings);
    p.removeAll();
    if (cfg.installs.isEmpty()) p.add(Ui.label("Aucune commande enregistrée.", 12, null));
    for (Install it : cfg.installs) {
      JCheckBox b = new JCheckBox(it.label, selected.contains(it.id));
      b.setOpaque(false);
      b.setFont(Ui.font(12.5f, false));
      b.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
      b.addActionListener(e -> {
        if (b.isSelected()) selected.add(it.id); else selected.remove(it.id);
      });
      Ui.Btn edit = new Ui.Btn("✎", Ui.Kind.ICON);
      edit.setToolTipText("Modifier");
      edit.addActionListener(e -> {
        if (editInstall(app, it, selected)) redraw.run();
      });
      Ui.Btn del = new Ui.Btn("✕", Ui.Kind.ICON);
      del.setToolTipText("Supprimer");
      del.addActionListener(e -> {
        if (!app.confirm("Supprimer la commande « " + it.label + " » ?")) return;
        cfg.installs.remove(it);
        selected.remove(it.id);
        app.store.settings.sbx = cfg;
        app.save();
        redraw.run();
      });
      JPanel side = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
      side.setOpaque(false);
      side.add(edit);
      side.add(del);
      JPanel row = new JPanel(new BorderLayout(6, 0));
      row.setOpaque(false);
      row.setAlignmentX(JComponent.LEFT_ALIGNMENT);
      row.add(b, BorderLayout.CENTER);
      row.add(side, BorderLayout.EAST);
      row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
      p.add(row);
    }
    Ui.Btn add = new Ui.Btn("+ Ajouter une commande", Ui.Kind.GHOST);
    add.setAlignmentX(JComponent.LEFT_ALIGNMENT);
    add.addActionListener(e -> {
      if (editInstall(app, null, selected)) redraw.run();
    });
    p.add(Box.createVerticalStrut(4));
    p.add(add);
    p.revalidate();
    p.repaint();
  }

  // Ajoute (item null) ou modifie une commande enregistrée. Une nouvelle commande est cochée d'office.
  private static boolean editInstall(Younesh app, Install item, Set<String> selected) {
    Ui.Modal m = new Ui.Modal(app, item == null ? "Ajouter une commande" : "Modifier la commande", "Enregistrer");
    JTextField label = Ui.input(item == null ? "" : item.label, "Plugin de l'équipe");
    JTextArea script = new JTextArea(item == null ? "" : item.script, 4, 40);
    script.setLineWrap(true);
    script.setFont(Ui.mono(12));
    script.setBackground(Ui.t().bg);
    script.setForeground(Ui.t().text);
    script.setCaretColor(Ui.t().text);
    script.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
    JScrollPane sp = new JScrollPane(script);
    sp.setBorder(BorderFactory.createLineBorder(Ui.t().border));
    m.field("Nom", label);
    m.field("Commande, lancée dans la sandbox", sp);
    m.validate = () -> !label.getText().isBlank() && !script.getText().isBlank();
    if (!m.open(app)) return false;
    Store.Settings st = app.store.settings;
    Config cfg = config(st);
    if (item != null) {
      item.label = label.getText().trim();
      item.script = script.getText().trim();
    } else {
      Install it = new Install();
      it.id = slug(label.getText());
      while (true) {
        String id = it.id;
        if (cfg.installs.stream().noneMatch(x -> x.id.equals(id))) break;
        it.id += "-2";
      }
      it.label = label.getText().trim();
      it.script = script.getText().trim();
      cfg.installs.add(it);
      selected.add(it.id);
    }
    st.sbx = cfg;
    app.save();
    return true;
  }

  static void existing(Younesh app, String folderId) {
    Ui.Modal m = new Ui.Modal(app, "Ouvrir une sandbox existante", null);
    JTextField filter = Ui.input("", "Filtrer par nom ou dossier…");
    m.field(null, filter);
    JPanel list = new JPanel();
    list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
    list.setOpaque(false);
    list.add(Ui.label("Recherche des sandboxes (sbx ls)…", 12, null));
    JPanel top = new JPanel(new BorderLayout());
    top.setOpaque(false);
    top.add(list, BorderLayout.NORTH);
    JScrollPane scroll = new JScrollPane(top);
    scroll.setBorder(null);
    scroll.setOpaque(false);
    scroll.getViewport().setOpaque(false);
    scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    scroll.setPreferredSize(new Dimension(440, 320));
    m.field(null, scroll);
    Ui.Btn nw = new Ui.Btn("Nouvelle sandbox…", Ui.Kind.NORMAL);
    nw.addActionListener(e -> {
      m.dispose();
      SwingUtilities.invokeLater(() -> newSandbox(app, folderId));
    });
    m.action(nw);
    Thread worker = new Thread(() -> {
      List<Existing> found = List.of();
      String error = null;
      try {
        found = list();
      } catch (IOException e) {
        error = e.getMessage();
      }
      List<Existing> result = found;
      String problem = error;
      SwingUtilities.invokeLater(() -> {
        // Les sandboxes déjà ouvertes dans Younesh passent en bas de la liste, avec un badge : un clic y ramène.
        List<Existing> sorted = new ArrayList<>(result);
        sorted.sort(java.util.Comparator.comparing(x -> isOpen(app, x)));
        Runnable draw = () -> {
          list.removeAll();
          String q = filter.getText().trim().toLowerCase(Locale.ROOT);
          List<Existing> shown = sorted.stream().filter(x -> (x.name() + " " + x.workspace()).toLowerCase(Locale.ROOT).contains(q)).toList();
          if (problem != null) list.add(Ui.label("<html><div style='width:380px'>" + esc(problem) + "</div></html>", 12, null));
          else if (result.isEmpty()) list.add(Ui.label("Aucune sandbox sur ce PC.", 12, null));
          else if (shown.isEmpty()) list.add(Ui.label("Aucune sandbox ne correspond.", 12, null));
          for (Existing x : shown) {
            boolean known = app.store.sessions.stream().anyMatch(s -> s.sbx != null && x.name().equals(s.sbx.projet));
            if (list.getComponentCount() > 0) list.add(Box.createVerticalStrut(4));
            list.add(existingRow(x, known, isOpen(app, x), () -> {
              m.dispose();
              SwingUtilities.invokeLater(() -> openExisting(app, x, folderId));
            }));
          }
          list.revalidate();
          list.repaint();
        };
        onChange(filter, draw);
        draw.run();
      });
    }, "younesh-sbx-ls");
    worker.setDaemon(true);
    worker.start();
    m.open(app);
  }

  private static boolean isOpen(Younesh app, Existing x) {
    return app.store.sessions.stream().anyMatch(s -> s.sbx != null && x.name().equals(s.sbx.projet) && app.running(s));
  }

  private static JComponent existingRow(Existing x, boolean known, boolean opened, Runnable open) {
    String sub = String.join(" · ", Stream.of(x.status(), x.workspace().isEmpty() ? null : Sidebar.shortPath(x.workspace()), known && !opened ? "déjà dans Younesh" : null)
      .filter(v -> v != null && !v.isEmpty()).toList());
    boolean[] hover = {false};
    JPanel r = new JPanel(new BorderLayout(10, 0)) {
      @Override
      protected void paintComponent(Graphics g0) {
        Theme t = Ui.t();
        Graphics2D g = Ui.smooth(g0);
        g.setColor(hover[0] ? t.hover : t.bg);
        g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
        g.setColor(hover[0] ? t.borderHover : t.border);
        g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
        g.dispose();
      }
    };
    r.setOpaque(false);
    r.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
    r.setAlignmentX(JComponent.LEFT_ALIGNMENT);
    r.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
    JLabel icon = Ui.label("⧉", 13, Theme.SANDBOX);
    JPanel text = new JPanel();
    text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
    text.setOpaque(false);
    text.add(textLabel(x.name(), 13));
    if (!sub.isEmpty()) text.add(Ui.label(sub, 11, null));
    r.add(icon, BorderLayout.WEST);
    r.add(text, BorderLayout.CENTER);
    if (opened) r.add(Ui.label("Déjà ouverte", 11, Theme.SANDBOX), BorderLayout.EAST);
    r.setMaximumSize(new Dimension(Integer.MAX_VALUE, r.getPreferredSize().height));
    r.addMouseListener(new MouseAdapter() {
      @Override
      public void mouseEntered(MouseEvent e) {
        hover[0] = true;
        r.repaint();
      }

      @Override
      public void mouseExited(MouseEvent e) {
        hover[0] = false;
        r.repaint();
      }

      @Override
      public void mouseClicked(MouseEvent e) {
        open.run();
      }
    });
    return r;
  }

  static void install(Younesh app, Store.Session s) {
    Ui.Modal m = new Ui.Modal(app, "Installer dans « " + s.sbx.projet + " »", "Préparer");
    Set<String> selected = new LinkedHashSet<>();
    m.field("À installer", installs(app, m, selected),
      "Les commandes se lancent seules dans une discussion d'installation dès que la sandbox tourne.");
    if (!m.open(app)) return;
    Config cfg = config(app.store.settings);
    List<Install> items = cfg.installs.stream().filter(it -> selected.contains(it.id)).toList();
    if (!items.isEmpty()) runWhenReady(app, s.sbx.projet, helper(app, "Installation · " + s.sbx.projet, s.cwd, s.folderId, installCommand(cfg, s.sbx.projet, items), false));
  }

  // ---------- Préparer le poste ----------

  static void setup(Younesh app) {
    Store.Settings st = app.store.settings;
    Config cfg = config(st);
    Ui.Modal m = new Ui.Modal(app, "Préparer le poste", null);
    m.width = 560;
    m.field(null, Ui.label("<html><div style='width:450px'>À faire une fois par PC. Chaque étape est lancée dans la discussion « Préparation du poste (sbx) ». "
      + "Les secrets sont demandés au lancement et ne sont jamais enregistrés.</div></html>", 12, null));
    JPanel list = new JPanel();
    list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
    list.setOpaque(false);
    if (cfg.setup.isEmpty()) list.add(Ui.label("Aucune étape configurée.", 12, null));
    for (Step step : cfg.setup) {
      if (list.getComponentCount() > 0) list.add(Box.createVerticalStrut(6));
      list.add(setupRow(app, step, false));
    }
    // Sous Windows : ce qu'il faut avant sbx (hyperviseur, winget, sbx), lancé en administrateur.
    if (Shells.WIN) {
      JPanel before = new JPanel();
      before.setLayout(new BoxLayout(before, BoxLayout.Y_AXIS));
      before.setOpaque(false);
      for (Step step : PREREQS) {
        if (before.getComponentCount() > 0) before.add(Box.createVerticalStrut(6));
        before.add(setupRow(app, step, true));
      }
      m.field(null, setupTitle("D'abord : sbx sur ce PC"));
      m.field(null, Ui.label("<html><div style='width:450px'>Sans ces trois étapes, sbx ne peut pas marcher. Chacune s'ouvre dans un PowerShell administrateur, "
        + "après la confirmation de Windows. Redémarre le PC après la première.</div></html>", 12, null));
      m.field(null, before);
      m.field(null, setupTitle("Ensuite"));
    }
    m.field(null, list);
    Ui.Btn config = new Ui.Btn("Configurer sbx", Ui.Kind.NORMAL);
    config.addActionListener(e -> configure(app));
    m.action(config);
    m.open(app);
  }

  // Ce qu'il faut sur un PC Windows avant sbx, d'après la doc de Docker. Chaque étape demande les droits
  // d'administrateur : elle s'ouvre dans un PowerShell à part, après la confirmation de Windows (UAC).
  static final List<Step> PREREQS = List.of(
    step("windows-hyperv", "Activer la plateforme d'hyperviseur Windows, puis redémarrer le PC", "Enable-WindowsOptionalFeature -Online -FeatureName HypervisorPlatform -All"),
    step("windows-winget", "Installer winget (inutile si « winget --version » répond déjà)",
      "Install-PackageProvider -Name NuGet -Force; Install-Module -Name Microsoft.WinGet.Client -Force -Repository PSGallery; Repair-WinGetPackageManager -AllUsers"),
    step("windows-sbx", "Installer sbx", "winget install -h Docker.sbx"));

  // Une étape admin a pu installer un programme : la discussion d'aide repart d'un shell qui relit le Path.
  private static boolean pathChanged;

  private static Step step(String id, String label, String cmd) {
    Step s = new Step();
    s.id = id;
    s.label = label;
    s.cmd = cmd;
    return s;
  }

  private static JLabel setupTitle(String text) {
    JLabel l = Ui.label(text, 13, null);
    l.setFont(Ui.font(13, true));
    return l;
  }

  // Le PowerShell caché qui ouvre l'autre, administrateur, laissé ouvert pour qu'on lise le résultat.
  // La commande passe encodée (-EncodedCommand) : ni guillemets ni « $ » à échapper.
  static List<String> adminCommand(String ps, String cmd) {
    String encoded = Base64.getEncoder().encodeToString(cmd.getBytes(StandardCharsets.UTF_16LE));
    return List.of(ps, "-NoProfile", "-NonInteractive", "-Command",
      "Start-Process -FilePath '" + ps + "' -Verb RunAs -ArgumentList '-NoExit','-NoProfile','-EncodedCommand','" + encoded + "'");
  }

  // Null quand la fenêtre administrateur s'est ouverte, sinon pourquoi pas. Attend la confirmation de Windows : hors EDT.
  private static String runAdmin(Step step) {
    String ps = Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe").toString();
    try {
      Process p = new ProcessBuilder(adminCommand(ps, step.cmd)).redirectErrorStream(true).start();
      CompletableFuture<String> out = CompletableFuture.supplyAsync(() -> read(p.getInputStream()));
      if (!p.waitFor(120, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        return "PowerShell n'a pas répondu.";
      }
      if (p.exitValue() == 0) return null;
      String why = out.join().trim();
      return why.toLowerCase(Locale.ROOT).matches("(?s).*(annul|cancel).*") ? "Annulé : Windows n'a pas donné les droits d'administrateur." : why;
    } catch (IOException e) {
      return e.getMessage();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return "Interrompu.";
    }
  }

  private static JComponent setupRow(Younesh app, Step step, boolean admin) {
    Store.Settings st = app.store.settings;
    JPanel r = new JPanel(new BorderLayout(10, 0)) {
      @Override
      protected void paintComponent(Graphics g0) {
        Theme t = Ui.t();
        Graphics2D g = Ui.smooth(g0);
        g.setColor(t.bg);
        g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
        g.setColor(t.border);
        g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
        g.dispose();
      }
    };
    r.setOpaque(false);
    r.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
    r.setAlignmentX(JComponent.LEFT_ALIGNMENT);
    JCheckBox done = new JCheckBox("", Boolean.TRUE.equals(st.sbxDone.get(step.id)));
    done.setOpaque(false);
    done.setToolTipText("Fait");
    done.addActionListener(e -> {
      st.sbxDone.put(step.id, done.isSelected());
      app.save();
    });
    JPanel info = new JPanel();
    info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
    info.setOpaque(false);
    info.add(textLabel(step.label, 13));
    JLabel code = Ui.label(step.cmd, 11, null);
    code.setFont(Ui.mono(11));
    info.add(code);
    Ui.Btn run = new Ui.Btn("Lancer", Ui.Kind.NORMAL);
    Runnable markDone = () -> {
      done.setSelected(true);
      st.sbxDone.put(step.id, true);
      app.save();
      run.setText("Relancer");
    };
    run.addActionListener(e -> {
      if (admin) {
        run.setEnabled(false);
        CompletableFuture.supplyAsync(() -> runAdmin(step)).thenAccept(error -> SwingUtilities.invokeLater(() -> {
          run.setEnabled(true);
          if (error != null) {
            app.toast(error);
            return;
          }
          markDone.run();
          pathChanged = true;
          app.toast("windows-hyperv".equals(step.id)
            ? "Une fenêtre PowerShell administrateur est ouverte. Quand elle a fini, redémarre le PC."
            : "Une fenêtre PowerShell administrateur est ouverte : suis-la jusqu'au bout.");
        }));
        return;
      }
      runSetupStep(step, helperShell(app, "Préparation du poste (sbx)"), app::error, cmd -> askSecrets(app, cmd), secrets -> {
        // Après une installation en administrateur, un shell neuf relit le Path : sbx y est trouvé.
        helper(app, "Préparation du poste (sbx)", System.getProperty("user.home"), null, step.cmd, true, secrets, pathChanged);
        pathChanged = false;
      }, app::toast, markDone);
    });
    JPanel side = new JPanel(new BorderLayout());
    side.setOpaque(false);
    side.add(run, BorderLayout.CENTER);
    r.add(done, BorderLayout.WEST);
    r.add(info, BorderLayout.CENTER);
    r.add(side, BorderLayout.EAST);
    r.setMaximumSize(new Dimension(Integer.MAX_VALUE, r.getPreferredSize().height));
    return r;
  }

  // Lance une étape de « Préparer le poste » (runSetupStep d'Electron) et rend true si elle est partie. Le secret entre
  // apostrophes est refusé avant d'être demandé (refuse) ; une erreur du lancement s'affiche (report). L'étape n'est
  // cochée qu'une fois lancée.
  static boolean runSetupStep(Step step, Shells.Shell shell, Consumer<String> refuse, Function<String, Map<String, String>> ask,
                              Consumer<Map<String, String>> launch, Consumer<String> report, Runnable markDone) {
    String problem = secretProblem(step.cmd, shell);
    if (problem != null) {
      refuse.accept(problem);
      return false;
    }
    Map<String, String> secrets = ask.apply(step.cmd);
    if (secrets == null) return false;
    try {
      launch.accept(secrets);
    } catch (RuntimeException e) {
      report.accept("Étape « " + step.label + " » : " + e.getMessage());
      return false;
    }
    markDone.run();
    return true;
  }

  // Le shell de la discussion d'aide : le sien si elle existe, sinon le shell par défaut.
  static Shells.Shell helperShell(Younesh app, String name) {
    Store.Session h = app.store.sessions.stream().filter(x -> name.equals(x.helper)).findFirst().orElse(null);
    return Shells.find(h != null && h.shell != null ? h.shell : app.store.settings.defaultShell);
  }

  static Set<String> secretNames(String cmd) {
    Set<String> names = new LinkedHashSet<>();
    Matcher mm = SECRET.matcher(cmd);
    while (mm.find()) names.add(mm.group(1));
    return names;
  }

  private static String family(Shells.Shell shell) {
    return shell == null ? "posix" : shell.family();
  }

  // Pour chaque caractère de cmd : 0 hors guillemets, '"' entre guillemets, '\'' entre apostrophes (le guillemet
  // ouvrant compte comme dehors, le fermant comme dedans). L'échappement suit le shell : \ (posix), ` (PowerShell),
  // ^ (cmd). L'apostrophe compte partout, cmd compris : un secret entre apostrophes y garderait les apostrophes.
  static char[] quotes(String cmd, String family) {
    char esc = "powershell".equals(family) ? '`' : "cmd".equals(family) ? '^' : '\\';
    char[] ctx = new char[cmd.length()];
    char q = 0;
    for (int i = 0; i < cmd.length(); i++) {
      char c = cmd.charAt(i);
      ctx[i] = q;
      if (q != '\'' && c == esc && i + 1 < cmd.length() && !("cmd".equals(family) && q == '"')) {
        ctx[++i] = q;
      } else if (q == 0 && (c == '"' || c == '\'')) {
        q = c;
      } else if (q == c) {
        q = 0;
      }
    }
    return ctx;
  }

  // Un {secret:NOM} dans un texte entre apostrophes : le shell n'y remplace pas les variables, et la commande partirait
  // avec « $env:NOM » au lieu de la valeur. Seul '{secret:NOM}', apostrophes collées au secret, reste accepté : elles
  // sont retirées. Rend le message à afficher, ou null.
  static String secretProblem(String cmd, Shells.Shell shell) {
    String name = quotedSecret(cmd, family(shell));
    if (name != null) {
        return "Dans cette commande, {secret:" + name + "} est dans un texte entre apostrophes ('…') : le shell n'y remplace pas "
          + "les variables, et le secret ne serait pas transmis.\n\nMets ce texte entre guillemets (\"…\") dans la configuration "
          + "(Configurer sbx), puis relance l'étape.";
    }
    return null;
  }

  // Le premier {secret:NOM} pris dans un texte entre apostrophes, lu avec les échappements de ce shell, ou null.
  private static String quotedSecret(String cmd, String family) {
    char[] ctx = quotes(cmd, family);
    Matcher m = SECRET.matcher(cmd);
    while (m.find()) if (ctx[m.start()] == '\'' && !wrapped(cmd, ctx, m.start(), m.end())) return m.group(1);
    return null;
  }

  // Sans shell connu (configuration enregistrée ou importée) : refusé dès qu'une des trois lectures des échappements
  // (\ pour bash, ` pour PowerShell, ^ pour cmd) voit le secret entre apostrophes. Rend le message, ou null.
  static String secretProblem(String cmd) {
    for (String family : List.of("posix", "powershell", "cmd")) {
      String name = quotedSecret(cmd, family);
      if (name != null) return "{secret:" + name + "} est entre apostrophes ('…') : le shell ne le remplacerait pas par le secret. "
        + "Mets-le entre guillemets (\"…\"), ou seul.";
    }
    return null;
  }

  // Le secret est seul entre ses guillemets : "{secret:NOM}" ou '{secret:NOM}'.
  private static boolean wrapped(String cmd, char[] ctx, int start, int end) {
    char q = ctx[start];
    return q != 0 && start > 0 && end < cmd.length() && cmd.charAt(start - 1) == q && ctx[start - 1] == 0
      && cmd.charAt(end) == q && ctx[end] == q;
  }

  // La commande tapée dans le shell : chaque {secret:NOM} devient la variable NOM du shell, entre guillemets, puis la
  // variable est effacée. En PowerShell, l'effacement est dans un finally : il a lieu même après Ctrl+C.
  // Ailleurs, Ctrl+C l'empêche : le shell d'aide est donc relancé à neuf avant l'étape suivante (helper).
  static String secretCommand(String cmd, Shells.Shell shell) {
    Set<String> names = secretNames(cmd);
    if (names.isEmpty()) return cmd;
    String family = family(shell);
    String problem = secretProblem(cmd, shell);
    if (problem != null) throw new IllegalArgumentException(problem);
    char[] ctx = quotes(cmd, family);
    Matcher m = SECRET.matcher(cmd);
    StringBuilder body = new StringBuilder();
    int last = 0;
    while (m.find()) {
      int start = m.start(), end = m.end();
      boolean whole = wrapped(cmd, ctx, start, end);
      boolean inDouble = ctx[start] == '"' && !whole;
      if (whole) {
        start--;
        end++;
      }
      char next = end < cmd.length() ? cmd.charAt(end) : ' ';
      boolean braces = Character.isLetterOrDigit(next) || next == '_' || next == ':';
      String n = m.group(1);
      String ref = switch (family) {
        case "powershell" -> braces ? "${env:" + n + "}" : "$env:" + n;
        case "cmd" -> inDouble ? "%" + n + "%" : "\"%" + n + "%\"";
        default -> {
          String v = braces ? "${" + n + "}" : "$" + n;
          yield inDouble ? v : "\"" + v + "\"";
        }
      };
      body.append(cmd, last, start).append(ref);
      last = end;
    }
    body.append(cmd.substring(last));
    if ("powershell".equals(family)) {
      return "try { " + body + " } finally { " + String.join("; ", names.stream().map(n -> "Remove-Item Env:" + n + " -ErrorAction SilentlyContinue").toList()) + " }";
    }
    if ("cmd".equals(family)) return body + " & " + String.join(" & ", names.stream().map(n -> "set \"" + n + "=\"").toList());
    return body + "; unset " + String.join(" ", names);
  }

  // Demande chaque {secret:NOM}, sans rien enregistrer. Rend { NOM: valeur } (vide sans secret), ou null si on annule.
  static Map<String, String> askSecrets(Younesh app, String cmd) {
    Set<String> names = secretNames(cmd);
    if (names.isEmpty()) return Map.of();
    Ui.Modal m = new Ui.Modal(app, "Secret requis", "Lancer");
    m.width = 420;
    Map<String, JPasswordField> fields = new LinkedHashMap<>();
    for (String n : names) {
      JPasswordField f = new JPasswordField();
      f.setFont(Ui.font(13, false));
      fields.put(n, f);
      m.field(n, f);
    }
    m.field(null, Ui.label("Utilisé pour cette commande uniquement, jamais enregistré par Younesh.", 11, null));
    m.validate = () -> fields.values().stream().allMatch(f -> f.getPassword().length > 0);
    if (!m.open(app)) return null;
    Map<String, String> values = new LinkedHashMap<>();
    fields.forEach((n, f) -> values.put(n, new String(f.getPassword())));
    return values;
  }

  // ---------- Configuration ----------

  static String problem(JsonElement el) {
    if (el == null || !el.isJsonObject()) return "Le fichier doit contenir un objet JSON.";
    JsonObject o = el.getAsJsonObject();
    JsonObject cli = o.get("cli") != null && o.get("cli").isJsonObject() ? o.getAsJsonObject("cli") : new JsonObject();
    for (String k : List.of("create", "open", "exec", "remove")) if (string(cli.get(k)).isEmpty()) return "Il manque la commande cli." + k + ".";
    if (!string(cli.get("exec")).contains("{script}")) return "cli.exec doit contenir {script}.";
    for (String[] lf : new String[][]{{"setup", "cmd"}, {"installs", "script"}}) {
      JsonElement items = o.get(lf[0]);
      if (items == null || !items.isJsonArray()) return "« " + lf[0] + " » doit être une liste.";
      for (JsonElement it : items.getAsJsonArray()) {
        JsonObject x = it.isJsonObject() ? it.getAsJsonObject() : new JsonObject();
        if (string(x.get("id")).isEmpty() || string(x.get("label")).isEmpty() || !(x.get(lf[1]) != null && x.get(lf[1]).isJsonPrimitive()))
          return "Chaque élément de « " + lf[0] + " » doit avoir id, label et " + lf[1] + ".";
        String secret = "setup".equals(lf[0]) && x.get("cmd").getAsJsonPrimitive().isString() ? secretProblem(x.get("cmd").getAsString()) : null;
        if (secret != null) return "Étape « " + string(x.get("label")) + " » : " + secret;
      }
    }
    return null;
  }

  private static Config parse(String text, JLabel error) {
    try {
      JsonElement el = JsonParser.parseString(text);
      String p = problem(el);
      error.setText(p == null ? " " : p);
      return p == null ? GSON.fromJson(el, Config.class) : null;
    } catch (JsonParseException e) {
      error.setText("JSON invalide : " + e.getMessage());
      return null;
    }
  }

  // Éditeur JSON coloré (clés, chaînes, nombres, true/false/null), sans retour à la ligne automatique.
  private static final Pattern JSON_TOKEN = Pattern.compile("(\"(?:[^\"\\\\\\n]|\\\\.)*\")(\\s*:)?|(-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)|\\b(true|false|null)\\b|([{}\\[\\],:])");

  private static JTextPane jsonEditor(String text) {
    JTextPane pane = new JTextPane() {
      @Override
      public boolean getScrollableTracksViewportWidth() {
        return getParent() == null || getUI().getPreferredSize(this).width <= getParent().getWidth();
      }
    };
    pane.putClientProperty(JTextPane.HONOR_DISPLAY_PROPERTIES, true);
    pane.setText(text);
    Runnable color = () -> {
      Theme t = Ui.t();
      StyledDocument doc = pane.getStyledDocument();
      String s;
      try {
        s = doc.getText(0, doc.getLength());
      } catch (BadLocationException e) {
        return;
      }
      doc.setCharacterAttributes(0, s.length(), style(t.text), true);
      Matcher mt = JSON_TOKEN.matcher(s);
      while (mt.find()) {
        int g = mt.group(1) != null ? (mt.group(2) != null ? 1 : 2) : mt.group(3) != null ? 3 : mt.group(4) != null ? 4 : 5;
        Color c = switch (g) {
          case 1 -> t.accentSoft;
          case 2 -> Theme.OK;
          case 3 -> Theme.ORANGE;
          case 4 -> Theme.SSH;
          default -> t.muted;
        };
        int end = g == 1 ? mt.end(1) : mt.end();
        doc.setCharacterAttributes(mt.start(), end - mt.start(), style(c), true);
      }
    };
    color.run();
    // Les changements de couleur ne déclenchent ni insertUpdate ni removeUpdate : pas de boucle.
    pane.getDocument().addDocumentListener(new DocumentListener() {
      @Override
      public void insertUpdate(DocumentEvent e) {
        SwingUtilities.invokeLater(color);
      }

      @Override
      public void removeUpdate(DocumentEvent e) {
        SwingUtilities.invokeLater(color);
      }

      @Override
      public void changedUpdate(DocumentEvent e) {
      }
    });
    return pane;
  }

  private static SimpleAttributeSet style(Color c) {
    SimpleAttributeSet a = new SimpleAttributeSet();
    StyleConstants.setForeground(a, c);
    return a;
  }

  static void configure(Younesh app) {
    Store.Settings st = app.store.settings;
    Ui.Modal m = new Ui.Modal(app, "Configurer sbx", "Enregistrer");
    m.width = 760;
    m.field(null, Ui.label("<html><div style='width:620px'><b>cli</b> : les commandes sbx (à changer seulement si sbx évolue). <b>setup</b> : la préparation du poste. "
      + "<b>installs</b> : ce qu'on peut installer dans une sandbox.<br>Variables : {projet}, {dossier}, {script}, {secret:NOM}.</div></html>", 12, null));
    JTextPane area = jsonEditor(GSON.toJson(config(st)));
    area.setFont(Ui.mono(12));
    area.setBackground(Ui.t().bg);
    area.setForeground(Ui.t().text);
    area.setCaretColor(Ui.t().text);
    area.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
    area.setCaretPosition(0);
    JScrollPane sp = new JScrollPane(area);
    sp.setBorder(BorderFactory.createLineBorder(Ui.t().border));
    sp.setPreferredSize(new Dimension(700, 400));
    m.field(null, sp);
    JLabel error = Ui.label(" ", 12, Theme.DANGER);
    m.field(null, error);

    Ui.Btn imp = new Ui.Btn("Importer…", Ui.Kind.NORMAL);
    imp.addActionListener(e -> {
      SystemFileChooser fc = new SystemFileChooser();
      fc.setFileFilter(new SystemFileChooser.FileNameExtensionFilter("JSON", "json"));
      if (fc.showOpenDialog(m) != SystemFileChooser.APPROVE_OPTION) return;
      try {
        String text = Files.readString(fc.getSelectedFile().toPath(), StandardCharsets.UTF_8);
        Config c = parse(text, error);
        area.setText(c != null ? GSON.toJson(c) : text);
        area.setCaretPosition(0);
      } catch (IOException ex) {
        error.setText("Lecture impossible : " + ex.getMessage());
      }
    });
    Ui.Btn exp = new Ui.Btn("Exporter…", Ui.Kind.NORMAL);
    exp.addActionListener(e -> {
      if (parse(area.getText(), error) == null) return;
      SystemFileChooser fc = new SystemFileChooser();
      fc.setSelectedFile(new java.io.File("younesh-sbx.json"));
      if (fc.showSaveDialog(m) != SystemFileChooser.APPROVE_OPTION) return;
      try {
        Files.writeString(fc.getSelectedFile().toPath(), area.getText(), StandardCharsets.UTF_8);
      } catch (IOException ex) {
        error.setText("Écriture impossible : " + ex.getMessage());
      }
    });
    Ui.Btn reset = new Ui.Btn("Par défaut", Ui.Kind.NORMAL);
    reset.addActionListener(e -> {
      area.setText(GSON.toJson(defaults()));
      area.setCaretPosition(0);
      parse(area.getText(), error);
    });
    m.action(imp);
    m.action(exp);
    m.action(reset);
    m.validate = () -> parse(area.getText(), error) != null;
    if (!m.open(app)) return;
    st.sbx = parse(area.getText(), error);
    app.save();
    app.toast("Configuration sbx enregistrée.", 3000);
  }

  // ---------- Petits outils ----------

  private static JLabel textLabel(String text, float size) {
    JLabel l = new JLabel(text) {
      @Override
      public Color getForeground() {
        return Ui.t().text;
      }
    };
    l.setFont(Ui.font(size, false));
    return l;
  }

  private static void onChange(JTextField f, Runnable run) {
    f.getDocument().addDocumentListener(new DocumentListener() {
      public void insertUpdate(DocumentEvent e) { run.run(); }
      public void removeUpdate(DocumentEvent e) { run.run(); }
      public void changedUpdate(DocumentEvent e) { run.run(); }
    });
  }

  private static String esc(String s) {
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}

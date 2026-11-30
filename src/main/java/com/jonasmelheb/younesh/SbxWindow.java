package com.jonasmelheb.younesh;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

// La fenêtre « Sandbox <projet> » : les commandes sbx d'une sandbox déjà créée, en quatre parties (réseau, ports,
// secret, autres). Chaque commande part en arrière-plan sans shell (SbxCommands.run) ; la sortie et l'erreur de sbx
// s'affichent telles quelles en bas de la fenêtre. Un format de sortie inattendu ne bloque rien : le texte brut s'affiche.
final class SbxWindow {
  private final Younesh app;
  private final Store.Session session;
  private final String projet;
  private final Ui.Modal m;
  private final JPanel rules = column(), ports = column();
  private final JTextArea output = new JTextArea(7, 60);
  private final JLabel status = Ui.label(" ", 12, Theme.DANGER);
  private final List<JComponent> actions = new ArrayList<>();
  private boolean busy;

  // Le bouton de la barre du haut, le clic droit et la palette : seulement pour une sandbox déjà créée.
  static boolean available(Store.Session s) {
    return s != null && s.sbx != null && s.sbx.created && !s.sbx.removed && s.sbx.projet != null && !s.sbx.projet.isBlank();
  }

  static void open(Younesh app, Store.Session s) {
    if (!available(s)) return;
    String bad = SbxCommands.projetProblem(s.sbx.projet);
    if (bad != null) {
      app.error(bad);
      return;
    }
    new SbxWindow(app, s).m.open(app);
  }

  private SbxWindow(Younesh app, Store.Session s) {
    this.app = app;
    this.session = s;
    this.projet = s.sbx.projet;
    m = new Ui.Modal(app, "Sandbox " + projet, null);
    m.width = 660;
    network();
    ports();
    secret();
    others();
    m.field(null, title("Sortie de sbx"));
    output.setEditable(false);
    output.setFont(Ui.mono(11.5f));
    output.setBackground(Ui.t().bg);
    output.setForeground(Ui.t().text);
    output.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
    output.setText("Les commandes lancées d'ici s'affichent ici, avec la réponse de sbx.");
    JScrollPane sp = new JScrollPane(output);
    sp.setBorder(BorderFactory.createLineBorder(Ui.t().border));
    sp.setPreferredSize(new Dimension(560, 140));
    m.field(null, sp);
    m.field(null, status);
    loadRules();
    loadPorts();
  }

  // ---------- Réseau ----------

  private void network() {
    m.field(null, title("Réseau"));
    m.field(null, Ui.label("<html><div style='width:470px'>Tout ce qu'aucune règle n'autorise est bloqué (règle default-deny-all). "
      + "Bloquer l'emporte sur autoriser.</div></html>", 12, null));
    m.field(null, rules);

    Ui.Segmented kind = new Ui.Segmented("Autoriser", "Bloquer");
    kind.setPreferredSize(new Dimension(190, 34));
    JTextField addresses = Ui.input("", "api.example.com, *.npmjs.org");
    JCheckBox everywhere = new JCheckBox("Pour toutes les sandboxes", false);
    everywhere.setOpaque(false);
    everywhere.setFont(Ui.font(12.5f, false));
    JTextField methods = Ui.input("", "GET, POST (toutes si vide)");
    JTextField path = Ui.input("", "/v1/** (tous si vide)");
    JComboBox<String> protocol = new JComboBox<>(new String[]{"tcp et udp", "tcp", "udp"});
    JLabel error = Ui.label(" ", 12, Theme.DANGER);

    JPanel options = new JPanel(new GridLayout(0, 1, 0, 6));
    options.setOpaque(false);
    options.add(labeled("Méthodes HTTP", methods));
    options.add(labeled("Chemin", path));
    options.add(labeled("Protocole", protocol));
    options.setVisible(false);
    Ui.Btn more = new Ui.Btn("Options ▸", Ui.Kind.GHOST);
    more.addActionListener(e -> {
      options.setVisible(!options.isVisible());
      more.setText(options.isVisible() ? "Options ▾" : "Options ▸");
      m.refit();
    });

    Ui.Btn add = button("Ajouter", Ui.Kind.PRIMARY);
    Runnable submit = () -> {
      String proto = protocol.getSelectedIndex() == 0 ? "" : (String) protocol.getSelectedItem();
      String problem = SbxCommands.ruleProblem(addresses.getText(), methods.getText(), path.getText(), proto);
      error.setText(problem == null ? " " : problem);
      if (problem != null) return;
      List<String> args = SbxCommands.policyAdd(kind.selected() == 0, addresses.getText(), everywhere.isSelected() ? null : projet,
        methods.getText(), path.getText(), proto);
      exec(List.of(args), ok -> {
        if (ok) addresses.setText("");
        loadRules();
      });
    };
    add.addActionListener(e -> submit.run());
    addresses.addActionListener(e -> submit.run());

    JPanel line = new JPanel(new BorderLayout(8, 0));
    line.setOpaque(false);
    line.add(kind, BorderLayout.WEST);
    line.add(addresses, BorderLayout.CENTER);
    line.add(add, BorderLayout.EAST);
    JPanel under = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    under.setOpaque(false);
    under.add(everywhere);
    under.add(Box.createHorizontalStrut(12));
    under.add(more);
    JPanel form = column();
    form.add(left(line));
    form.add(Box.createVerticalStrut(6));
    form.add(left(under));
    form.add(left(options));
    form.add(left(error));
    m.field("Nouvelle règle", form);
  }

  private void loadRules() {
    loading(rules, "Lecture des règles (sbx policy ls)…");
    background(() -> {
      SbxCommands.Result json = SbxCommands.run(SbxCommands.policyList(projet));
      List<SbxCommands.Rule> found = json.ok() ? SbxCommands.rules(json.out()) : null;
      if (found != null) return () -> drawRules(found);
      // Format inattendu : la sortie texte, avec les RULE_ID, telle quelle.
      SbxCommands.Result text = json.ok() ? SbxCommands.run(SbxCommands.policyListText(projet)) : json;
      return () -> {
        raw(rules, text);
        if (text.ok()) manualRemove();
      };
    }, msg -> message(rules, msg));
  }

  // Liste de sbx illisible : un champ pour retirer une règle de cette sandbox par son adresse, une à la fois.
  private void manualRemove() {
    JTextField address = Ui.input("", "Adresse de la règle à retirer (cette sandbox)");
    JLabel error = Ui.label(" ", 12, Theme.DANGER);
    Ui.Btn rm = button("Retirer", Ui.Kind.NORMAL);
    rm.addActionListener(e -> {
      String problem = SbxCommands.resourceProblem(address.getText());
      error.setText(problem == null ? " " : problem);
      if (problem == null) exec(List.of(SbxCommands.policyRemoveResource(projet, address.getText())), ok -> loadRules());
    });
    JPanel line = new JPanel(new BorderLayout(8, 0));
    line.setOpaque(false);
    line.add(address, BorderLayout.CENTER);
    line.add(rm, BorderLayout.EAST);
    rules.add(Box.createVerticalStrut(6));
    rules.add(left(line));
    rules.add(left(error));
    refresh(rules);
  }

  private void drawRules(List<SbxCommands.Rule> all) {
    rules.removeAll();
    List<SbxCommands.Rule> here = new ArrayList<>(), global = new ArrayList<>();
    for (SbxCommands.Rule r : all) {
      if (!r.network()) continue;
      // Comme la version Electron : globales d'un côté, le reste de l'autre (une autre sandbox y est nommée, sans Retirer).
      if (r.global()) global.add(r); else here.add(r);
    }
    group("Cette sandbox", here, "Aucune règle propre à cette sandbox.");
    rules.add(Box.createVerticalStrut(8));
    group("Toutes les sandboxes", global, "Aucune règle globale.");
    refresh(rules);
  }

  private void group(String name, List<SbxCommands.Rule> list, String none) {
    JLabel h = Ui.label(name + (list.isEmpty() ? "" : " (" + list.size() + ")"), 12, null);
    h.setFont(Ui.font(12, true));
    rules.add(left(h));
    rules.add(Box.createVerticalStrut(4));
    if (list.isEmpty()) rules.add(left(Ui.label(none, 12, null)));
    for (SbxCommands.Rule r : list) {
      rules.add(left(ruleRow(r)));
      rules.add(Box.createVerticalStrut(4));
    }
  }

  private JComponent ruleRow(SbxCommands.Rule r) {
    boolean allow = "allow".equals(r.decision()), deny = "deny".equals(r.decision());
    JLabel decision = Ui.label(allow ? "Autorisé" : deny ? "Bloqué" : "—", 12, allow ? Theme.OK : deny ? Theme.DANGER : null);
    decision.setPreferredSize(new Dimension(70, 18));
    JPanel text = column();
    JLabel res = Ui.label(String.join(", ", r.resources()), 12, Ui.t().text);
    res.setFont(Ui.mono(12));
    text.add(left(res));
    String sub = String.join(" · ", java.util.stream.Stream.of(r.id(), r.global() || r.of(projet) ? null : r.scope(), r.detail())
      .filter(x -> x != null && !x.isBlank()).toList());
    if (!sub.isEmpty()) text.add(left(Ui.label(sub, 11, null)));
    JComponent side;
    if (r.removable(projet)) {
      Ui.Btn rm = button("Retirer", Ui.Kind.NORMAL);
      rm.addActionListener(e -> removeRule(r));
      side = rm;
    } else {
      boolean kit = r.id() != null && r.id().startsWith("kit:") || "provisioned".equalsIgnoreCase(r.createdVia());
      boolean added = "added".equalsIgnoreCase(r.createdVia());
      side = Ui.label(kit ? "kit" : added ? "" : "par défaut", 11, null);
      side.setToolTipText(added ? "Règle d'une autre portée ou sans id lisible : elle ne se retire pas d'ici."
        : "Règle fournie par sbx : elle ne se retire pas d'ici.");
    }
    return card(decision, text, side);
  }

  private void removeRule(SbxCommands.Rule r) {
    List<String> args = SbxCommands.policyRemove(projet, r);
    if (args == null) return;
    if (r.global() && !app.confirm("Cette règle vaut pour toutes les sandboxes, pas seulement « " + projet + " ». La retirer pour toutes ?\n\n"
      + String.join(", ", r.resources()))) return;
    exec(List.of(args), ok -> loadRules());
  }

  // ---------- Ports ----------

  private void ports() {
    m.field(null, title("Ports"));
    m.field(null, ports);
    JTextField spec = Ui.input("", "8080:3000");
    JLabel error = Ui.label(" ", 12, Theme.DANGER);
    Ui.Btn publish = button("Publier", Ui.Kind.NORMAL);
    Ui.Btn unpublish = button("Retirer", Ui.Kind.GHOST);
    unpublish.setToolTipText("Retire le port écrit dans le champ");
    Consumer<Boolean> go = pub -> {
      String problem = SbxCommands.portProblem(spec.getText());
      error.setText(problem == null ? " " : problem);
      if (problem != null) return;
      exec(List.of(pub ? SbxCommands.portPublish(projet, spec.getText()) : SbxCommands.portUnpublish(projet, spec.getText())), ok -> {
        if (ok) spec.setText("");
        loadPorts();
      });
    };
    publish.addActionListener(e -> go.accept(true));
    unpublish.addActionListener(e -> go.accept(false));
    spec.addActionListener(e -> go.accept(true));
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
    buttons.setOpaque(false);
    buttons.add(publish);
    buttons.add(unpublish);
    JPanel line = new JPanel(new BorderLayout(8, 0));
    line.setOpaque(false);
    line.add(spec, BorderLayout.CENTER);
    line.add(buttons, BorderLayout.EAST);
    m.field("Port ([[IP:]port hôte:]port sandbox[/tcp|/udp])", line);
    m.field(null, error);
  }

  private void loadPorts() {
    loading(ports, "Lecture des ports (sbx port ls)…");
    background(() -> {
      SbxCommands.Result json = SbxCommands.run(SbxCommands.portList(projet));
      List<SbxCommands.Port> found = json.ok() ? SbxCommands.ports(json.out()) : null;
      if (found != null) return () -> drawPorts(found);
      SbxCommands.Result text = SbxCommands.run(SbxCommands.portListText(projet));
      return () -> raw(ports, text);
    }, msg -> message(ports, msg));
  }

  private void drawPorts(List<SbxCommands.Port> list) {
    ports.removeAll();
    if (list.isEmpty()) ports.add(left(Ui.label("Aucun port publié.", 12, null)));
    for (SbxCommands.Port p : list) {
      JLabel l = Ui.label(p.label(), 12, Ui.t().text);
      l.setFont(Ui.mono(12));
      Ui.Btn rm = button("Retirer", Ui.Kind.NORMAL);
      rm.addActionListener(e -> exec(List.of(SbxCommands.portUnpublish(projet, p.spec())), ok -> loadPorts()));
      ports.add(left(card(Ui.label("⇄", 13, Theme.SANDBOX), l, rm)));
      ports.add(Box.createVerticalStrut(4));
    }
    refresh(ports);
  }

  // ---------- Secret ----------

  // sbx demande la valeur lui-même : la commande est tapée dans la discussion « Commandes sbx · <projet> », où
  // l'utilisateur tape le secret directement dans sbx. Younesh ne le voit pas, ne le garde pas et ne l'écrit nulle part.
  private void secret() {
    m.field(null, title("Secret"));
    JComboBox<String> service = new JComboBox<>(SbxCommands.SERVICES.toArray(new String[0]));
    service.setSelectedItem("anthropic");
    Ui.Btn set = button("Définir pour cette sandbox", Ui.Kind.NORMAL);
    set.addActionListener(e -> {
      String sv = (String) service.getSelectedItem();
      if (SbxCommands.serviceProblem(sv) != null) return;
      String name = "Commandes sbx · " + projet;
      m.dispose();
      SwingUtilities.invokeLater(() -> {
        Sbx.helper(app, name, session.cwd, session.folderId, SbxCommands.secretLine(sv, projet), true);
        app.toast("Tape la valeur dans « " + name + " » : sbx la demande lui-même, Younesh ne la voit pas.", 9000);
      });
    });
    JPanel line = new JPanel(new BorderLayout(8, 0));
    line.setOpaque(false);
    line.add(service, BorderLayout.CENTER);
    line.add(set, BorderLayout.EAST);
    m.field("Service", line);
    m.field(null, Ui.label("<html><div style='width:470px'>La commande s'ouvre dans un terminal : tu y tapes la valeur, que sbx garde. "
      + "Younesh ne la voit pas et ne l'enregistre pas.</div></html>", 11, null));
  }

  // ---------- Autres ----------

  private void others() {
    m.field(null, title("Autres"));
    Ui.Btn details = button("Détails", Ui.Kind.NORMAL);
    details.setToolTipText("sbx inspect " + projet);
    details.addActionListener(e -> exec(List.of(SbxCommands.inspect(projet)), ok -> { }));
    Ui.Btn stop = button("Arrêter la sandbox", Ui.Kind.NORMAL);
    stop.addActionListener(e -> {
      if (!app.confirm("Arrêter la sandbox « " + projet + " » ?\n\nClaude s'arrête avec elle. « Rouvrir Claude dans la sandbox » la relance.")) return;
      exec(List.of(SbxCommands.stop(projet)), ok -> { });
    });
    JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
    line.setOpaque(false);
    line.add(details);
    line.add(stop);
    m.field(null, line);
  }

  // ---------- Exécution ----------

  private interface Work {
    Runnable call() throws IOException;
  }

  // Hors EDT ; le résultat (ou le message d'erreur, sbx absent compris) revient sur l'EDT.
  private static void background(Work work, Consumer<String> failed) {
    Thread t = new Thread(() -> {
      Runnable done;
      try {
        done = work.call();
      } catch (IOException e) {
        String msg = e.getMessage();
        done = () -> failed.accept(msg);
      }
      SwingUtilities.invokeLater(done);
    }, "younesh-sbx-commandes");
    t.setDaemon(true);
    t.start();
  }

  // Une action (ou plusieurs à la suite) : boutons grisés pendant ce temps, sortie de sbx affichée telle quelle.
  // then reçoit true si toutes ont réussi. La première qui échoue arrête les suivantes.
  private void exec(List<List<String>> commands, Consumer<Boolean> then) {
    if (busy || commands.isEmpty()) return;
    setBusy(true);
    output.setText("$ sbx " + String.join(" ", commands.get(0)) + "\n…");
    status.setText(" ");
    background(() -> {
      StringBuilder shown = new StringBuilder();
      boolean ok = true;
      for (List<String> args : commands) {
        SbxCommands.Result r = SbxCommands.run(args);
        shown.append(r.shown());
        if (!r.ok()) {
          ok = false;
          break;
        }
      }
      boolean success = ok;
      return () -> {
        setBusy(false);
        show(shown.toString(), success ? " " : "sbx a refusé la commande : sa réponse est ci-dessus.");
        then.accept(success);
      };
    }, msg -> {
      setBusy(false);
      show(msg, msg);
    });
  }

  private void show(String text, String state) {
    output.setText(text);
    output.setCaretPosition(0);
    status.setText(state);
  }

  private void setBusy(boolean b) {
    busy = b;
    for (JComponent c : actions) c.setEnabled(!b);
  }

  // ---------- Petits morceaux ----------

  private Ui.Btn button(String text, Ui.Kind kind) {
    Ui.Btn b = new Ui.Btn(text, kind);
    actions.add(b);
    return b;
  }

  private void loading(JPanel p, String text) {
    p.removeAll();
    p.add(left(Ui.label(text, 12, null)));
    refresh(p);
  }

  private void message(JPanel p, String text) {
    p.removeAll();
    p.add(left(Ui.label("<html><div style='width:470px'>" + esc(text) + "</div></html>", 12, Theme.DANGER)));
    refresh(p);
  }

  // La sortie texte de sbx (ou son erreur), telle quelle.
  private void raw(JPanel p, SbxCommands.Result r) {
    p.removeAll();
    String text = r.ok() ? SbxCommands.plain(r.out()).strip() : r.shown().strip();
    JTextArea a = new JTextArea(text.isEmpty() ? "(sbx n'a rien répondu)" : text);
    a.setEditable(false);
    a.setFont(Ui.mono(11.5f));
    a.setBackground(Ui.t().bg);
    a.setForeground(r.ok() ? Ui.t().text : Theme.DANGER);
    a.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
    JScrollPane sp = new JScrollPane(a);
    sp.setBorder(BorderFactory.createLineBorder(Ui.t().border));
    sp.setPreferredSize(new Dimension(560, Math.min(180, a.getPreferredSize().height + 16)));
    p.add(left(sp));
    refresh(p);
  }

  private void refresh(JPanel p) {
    p.revalidate();
    p.repaint();
    if (m.isShowing()) m.refit();
  }

  private static JLabel title(String text) {
    JLabel l = Ui.label(text, 14, Ui.t().text);
    l.setFont(Ui.font(14, true));
    l.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
    return l;
  }

  private static JPanel column() {
    JPanel p = new JPanel();
    p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
    p.setOpaque(false);
    return p;
  }

  private static JComponent left(JComponent c) {
    c.setAlignmentX(JComponent.LEFT_ALIGNMENT);
    return c;
  }

  private static JComponent labeled(String label, JComponent input) {
    JPanel p = new JPanel(new BorderLayout(8, 0));
    p.setOpaque(false);
    JLabel l = Ui.label(label, 12, null);
    l.setPreferredSize(new Dimension(110, 20));
    p.add(l, BorderLayout.WEST);
    p.add(input, BorderLayout.CENTER);
    return p;
  }

  // Une ligne encadrée : à gauche, au milieu, à droite (comme les lignes de « Préparer le poste »).
  private static JComponent card(JComponent west, JComponent center, JComponent east) {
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
    r.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 8));
    r.add(west, BorderLayout.WEST);
    r.add(center, BorderLayout.CENTER);
    r.add(east, BorderLayout.EAST);
    r.setMaximumSize(new Dimension(Integer.MAX_VALUE, r.getPreferredSize().height));
    return r;
  }

  private static String esc(String s) {
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br>");
  }
}

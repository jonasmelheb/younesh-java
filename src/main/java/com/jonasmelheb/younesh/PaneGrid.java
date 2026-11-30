package com.jonasmelheb.younesh;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

// La zone des terminaux : la discussion active seule, ou de 2 à 4 panneaux (disposition dans Panes) séparés par deux
// séparateurs déplaçables à la souris. Chaque terminal est posé une fois pour toutes dans son panneau, et le panneau
// dans cette zone : on ne fait ensuite que le placer, le montrer ou le cacher, comme le CardLayout d'avant. Le terminal
// garde donc exactement sa souris, sa sélection, ses liens et son presse-papiers ; JediTerm suit la nouvelle taille
// et la donne au pty.
final class PaneGrid extends JPanel {
  static final int GAP = 6;

  private final Map<String, Pane> panes = new LinkedHashMap<>();
  private final JComponent empty;
  private final Divider vertical = new Divider(true), horizontal = new Divider(false);
  private List<String> shown = List.of();
  private double x = 0.5, y = 0.5;
  private Runnable onMoved = () -> { };

  PaneGrid(JComponent empty) {
    super(null);
    this.empty = empty;
    add(vertical);
    add(horizontal);
    add(empty);
  }

  void add(String id, Pane pane) {
    panes.put(id, pane);
    pane.setVisible(false);
    add(pane);
  }

  void remove(String id) {
    Pane p = panes.remove(id);
    if (p != null) remove(p);
  }

  Pane pane(String id) {
    return panes.get(id);
  }

  // Les ids à montrer : aucun (la page vide), un (plein écran) ou jusqu'à 4 panneaux.
  void show(List<String> ids, String active, Function<String, String> names) {
    shown = List.copyOf(ids);
    boolean split = shown.size() > 1;
    for (Map.Entry<String, Pane> e : panes.entrySet()) {
      boolean visible = shown.contains(e.getKey());
      Pane p = e.getValue();
      p.setState(split, e.getKey().equals(active), names.apply(e.getKey()));
      if (p.isVisible() != visible) p.setVisible(visible);
    }
    empty.setVisible(shown.isEmpty());
    revalidate();
    repaint();
  }

  void setRatios(double x, double y) {
    this.x = Panes.clamp(x);
    this.y = Panes.clamp(y);
    revalidate();
  }

  double ratioX() {
    return x;
  }

  double ratioY() {
    return y;
  }

  // Appelé quand on lâche un séparateur : de quoi enregistrer la disposition.
  void onMoved(Runnable r) {
    onMoved = r;
  }

  @Override
  public void doLayout() {
    int w = getWidth(), h = getHeight();
    empty.setBounds(0, 0, w, h);
    Panes.Layout l = Panes.layout(Math.max(1, shown.size()), w, h, x, y, GAP);
    for (int i = 0; i < shown.size() && i < l.panes().length; i++) {
      Pane p = panes.get(shown.get(i));
      if (p != null) p.setBounds(l.panes()[i]);
    }
    place(vertical, l.vertical());
    place(horizontal, l.horizontal());
  }

  private static void place(Divider d, Rectangle r) {
    d.setVisible(r != null);
    if (r != null) d.setBounds(r);
  }

  // Le séparateur : un trait de 1 px au milieu d'une bande de 6 px, en accent au survol (comme #split-divider).
  private final class Divider extends JComponent {
    private final boolean columns;
    private boolean hover, dragging;

    Divider(boolean columns) {
      this.columns = columns;
      setCursor(Cursor.getPredefinedCursor(columns ? Cursor.E_RESIZE_CURSOR : Cursor.N_RESIZE_CURSOR));
      setToolTipText(null);
      MouseAdapter m = new MouseAdapter() {
        @Override
        public void mouseEntered(MouseEvent e) {
          hover = true;
          repaint();
        }

        @Override
        public void mouseExited(MouseEvent e) {
          hover = false;
          repaint();
        }

        @Override
        public void mousePressed(MouseEvent e) {
          dragging = true;
        }

        @Override
        public void mouseDragged(MouseEvent e) {
          Point p = javax.swing.SwingUtilities.convertPoint(Divider.this, e.getPoint(), PaneGrid.this);
          if (columns) x = Panes.clamp((p.x - GAP / 2.0) / Math.max(1, PaneGrid.this.getWidth() - GAP));
          else y = Panes.clamp((p.y - GAP / 2.0) / Math.max(1, PaneGrid.this.getHeight() - GAP));
          PaneGrid.this.revalidate();
          PaneGrid.this.repaint();
        }

        @Override
        public void mouseReleased(MouseEvent e) {
          if (!dragging) return;
          dragging = false;
          onMoved.run();
        }
      };
      addMouseListener(m);
      addMouseMotionListener(m);
    }

    @Override
    protected void paintComponent(Graphics g) {
      Theme t = Ui.t();
      g.setColor(t.termBg);
      g.fillRect(0, 0, getWidth(), getHeight());
      boolean on = hover || dragging;
      int size = on ? 2 : 1;
      g.setColor(on ? t.accent : t.border);
      if (columns) g.fillRect((getWidth() - size) / 2, 0, size, getHeight());
      else g.fillRect(0, (getHeight() - size) / 2, getWidth(), size);
    }
  }

  // Un panneau : l'en-tête (nom de la discussion et ×, seulement à plusieurs) au-dessus du terminal.
  // Le panneau actif a un liseré sous son en-tête ; les autres sont légèrement atténués, comme la version Electron.
  // Le voile est peint par-dessus le terminal sans aucun composant devant lui : la souris va toujours au terminal.
  static final class Pane extends JPanel {
    final Term term;
    private final JPanel head = new JPanel(new BorderLayout(6, 0));
    private boolean split, focused;
    private final JLabel name = new JLabel() {
      @Override
      public Color getForeground() {
        return focused ? Ui.t().text : Ui.t().muted;
      }
    };

    Pane(Term term, Runnable close) {
      super(new BorderLayout());
      this.term = term;
      setOpaque(true);
      head.setOpaque(false);
      head.setBorder(BorderFactory.createEmptyBorder(0, 12, 2, 6));
      head.setPreferredSize(new Dimension(10, 28));
      name.setFont(Ui.font(13, false));
      Ui.Btn x = new Ui.Btn("✕", Ui.Kind.GHOST);
      x.setFont(Ui.font(12, false));
      x.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
      x.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
      x.setToolTipText("Fermer le panneau");
      x.addActionListener(e -> close.run());
      head.add(name, BorderLayout.CENTER);
      head.add(x, BorderLayout.EAST);
      head.setVisible(false);
      add(head, BorderLayout.NORTH);
      add(term.view, BorderLayout.CENTER);
    }

    void setState(boolean split, boolean focused, String title) {
      boolean changed = this.split != split || this.focused != focused;
      this.split = split;
      this.focused = focused;
      if (!java.util.Objects.equals(name.getText(), title)) name.setText(title);
      name.setToolTipText(title);
      if (head.isVisible() != split) head.setVisible(split);
      if (changed) {
        revalidate();
        repaint();
      }
    }

    // Le clic tombe dans l'en-tête (nom ou ×) : il ne rend pas le panneau actif. Sinon, un × sur un panneau inactif
    // l'activait à l'appui puis le fermait au relâché, et c'était son voisin qui devenait actif.
    boolean inHead(java.awt.Component c) {
      return javax.swing.SwingUtilities.isDescendingFrom(c, head);
    }

    boolean dimmed() {
      return split && !focused;
    }

    @Override
    protected void paintComponent(Graphics g0) {
      Theme t = Ui.t();
      g0.setColor(t.termBg);
      g0.fillRect(0, 0, getWidth(), getHeight());
      if (!split) return;
      int hh = head.getHeight();
      g0.setColor(t.border);
      g0.fillRect(0, hh - 1, getWidth(), 1);
      if (focused) {
        g0.setColor(t.accent);
        g0.fillRect(0, hh - 2, getWidth(), 2);
      }
    }

    // Le voile des panneaux inactifs, par-dessus le terminal.
    @Override
    protected void paintChildren(Graphics g0) {
      super.paintChildren(g0);
      if (!dimmed()) return;
      Graphics2D g = (Graphics2D) g0.create();
      Rectangle v = term.view.getBounds();
      Color veil = Ui.t().termBg;
      g.setColor(new Color(veil.getRed(), veil.getGreen(), veil.getBlue(), 71));   // opacité .72 du terminal
      g.fillRect(v.x, v.y, v.width, v.height);
      g.dispose();
    }

    // Le terminal se repeint seul (curseur, sortie) : un panneau voilé repart de lui-même pour garder le voile.
    @Override
    public boolean isOptimizedDrawingEnabled() {
      return !dimmed();
    }

    @Override
    protected boolean isPaintingOrigin() {
      return dimmed();
    }
  }
}

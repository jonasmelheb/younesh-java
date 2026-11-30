package com.jonasmelheb.younesh;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Predicate;

// Les discussions visibles dans la même page, jusqu'à 4 : la liste de leurs ids, dans l'ordre des places.
// Liste vide : une seule discussion, l'active, en plein écran (comme avant). Sinon, de 2 à 4 panneaux :
//  - 2 : gauche | droite ;
//  - 3 : la première à gauche sur toute la hauteur, la deuxième en haut à droite, la troisième en bas à droite ;
//  - 4 : grille 2 × 2, la quatrième sous la première.
// Passer de 3 à 4 ne coupe que la colonne de gauche : les panneaux déjà là ne bougent pas, et l'inverse en retirant.
// Fonctions pures, sans Swing : elles rendent une nouvelle liste (voir PaneGrid pour l'affichage).
final class Panes {
  static final int MAX = 4;
  static final double MIN_RATIO = 0.2, MAX_RATIO = 0.8;

  private Panes() {
  }

  // « Ouvrir à côté » : ajoute un panneau tant qu'il y en a moins de 4, sinon remplace le panneau actif.
  // Sans panneau, la discussion active et la nouvelle se partagent la page.
  static List<String> open(List<String> panes, String active, String id) {
    List<String> out = new ArrayList<>(panes);
    if (id == null || out.contains(id)) return out;
    if (out.isEmpty()) {
      if (active == null || active.equals(id)) return out;
      out.add(active);
      out.add(id);
    } else if (out.size() < MAX) {
      out.add(id);
    } else {
      out.set(slot(out, active), id);
    }
    return out;
  }

  // Clic simple dans la barre latérale : la discussion choisie prend la place du panneau actif. Déjà dans un panneau,
  // elle y reste (une discussion n'apparaît jamais deux fois).
  static List<String> replace(List<String> panes, String active, String id) {
    List<String> out = new ArrayList<>(panes);
    if (id == null || out.isEmpty() || out.contains(id)) return out;
    out.set(slot(out, active), id);
    return out;
  }

  // Retire un panneau ; les autres se réarrangent (4 → 3 → 2). Seul, le dernier repasse en plein écran.
  static List<String> remove(List<String> panes, String id) {
    List<String> out = new ArrayList<>(panes);
    out.remove(id);
    if (out.size() < 2) out.clear();
    return out;
  }

  // Les panneaux enregistrés, au redémarrage : sans doublon, sans les discussions disparues, 4 au plus.
  // Il en faut au moins deux, sinon une seule discussion comme avant.
  static List<String> restore(List<String> saved, Predicate<String> exists) {
    List<String> out = new ArrayList<>();
    if (saved == null) return out;
    for (String id : new LinkedHashSet<>(saved)) {
      if (id != null && exists.test(id) && out.size() < MAX) out.add(id);
    }
    if (out.size() < 2) out.clear();
    return out;
  }

  // Le panneau suivant (dir = 1) ou précédent (dir = -1), en boucle ; null sans panneau.
  static String next(List<String> panes, String active, int dir) {
    if (panes.size() < 2) return null;
    int i = panes.indexOf(active);
    if (i < 0) return panes.get(0);
    return panes.get(Math.floorMod(i + dir, panes.size()));
  }

  static double clamp(double ratio) {
    if (Double.isNaN(ratio)) return 0.5;
    return Math.max(MIN_RATIO, Math.min(MAX_RATIO, ratio));
  }

  // La place de chaque panneau et des séparateurs dans une zone w × h. x : part de la colonne de gauche ;
  // y : part de la rangée du haut, commune aux deux colonnes. gap : épaisseur des séparateurs.
  // vertical est null avec un seul panneau ; horizontal est null tant qu'aucune colonne n'a deux panneaux.
  record Layout(Rectangle[] panes, Rectangle vertical, Rectangle horizontal) {
  }

  static Layout layout(int n, int w, int h, double x, double y, int gap) {
    w = Math.max(0, w);
    h = Math.max(0, h);
    if (n <= 1) return new Layout(new Rectangle[]{new Rectangle(0, 0, w, h)}, null, null);
    int left = (int) Math.round(Math.max(0, w - gap) * clamp(x));
    int rightX = left + gap, rightW = Math.max(0, w - rightX);
    int top = (int) Math.round(Math.max(0, h - gap) * clamp(y));
    int bottomY = top + gap, bottomH = Math.max(0, h - bottomY);
    Rectangle vertical = new Rectangle(left, 0, gap, h);
    if (n == 2) return new Layout(new Rectangle[]{new Rectangle(0, 0, left, h), new Rectangle(rightX, 0, rightW, h)}, vertical, null);
    Rectangle topRight = new Rectangle(rightX, 0, rightW, top), bottomRight = new Rectangle(rightX, bottomY, rightW, bottomH);
    if (n == 3) {
      return new Layout(new Rectangle[]{new Rectangle(0, 0, left, h), topRight, bottomRight}, vertical, new Rectangle(rightX, top, rightW, gap));
    }
    return new Layout(new Rectangle[]{new Rectangle(0, 0, left, top), topRight, bottomRight, new Rectangle(0, bottomY, left, bottomH)},
      vertical, new Rectangle(0, top, w, gap));
  }

  // Le panneau actif, ou le dernier si l'active n'est dans aucun.
  private static int slot(List<String> panes, String active) {
    int i = panes.indexOf(active);
    return i < 0 ? panes.size() - 1 : i;
  }
}

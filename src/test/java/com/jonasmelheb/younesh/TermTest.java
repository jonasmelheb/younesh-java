package com.jonasmelheb.younesh;

import com.jediterm.core.input.MouseEvent;
import com.jediterm.core.input.MouseWheelEvent;
import com.jediterm.terminal.ArrayTerminalDataStream;
import com.jediterm.terminal.HyperlinkStyle;
import com.jediterm.terminal.TerminalDisplay;
import com.jediterm.terminal.TerminalOutputStream;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.emulator.JediEmulator;
import com.jediterm.terminal.emulator.mouse.MouseButtonCodes;
import com.jediterm.terminal.emulator.mouse.MouseEventProcessingSettings;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import org.junit.jupiter.api.Test;

import java.awt.event.InputEvent;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TermTest {
  private static final String ESC = "\u001b";

  private static String link(String uri) {
    return ESC + "]8;;" + uri + ESC + "\\";
  }

  // Un écran sans fenêtre : la sortie passe par le vrai émulateur de JediTerm, puis on lit le style de chaque case.
  private static TerminalTextBuffer play(String out) throws Exception {
    StyleState style = new StyleState();
    TerminalTextBuffer buffer = new TerminalTextBuffer(80, 5, style);
    play(new Term.LinkTerminal(display(), buffer, style), out);
    return buffer;
  }

  private static void play(Term.LinkTerminal terminal, String out) throws Exception {
    terminal.setUrlHyperlinkFilter(Term::links);
    JediEmulator emulator = new JediEmulator(new ArrayTerminalDataStream(out.toCharArray()), terminal);
    while (emulator.hasNext()) emulator.next();
  }

  private static TerminalDisplay display() {
    return (TerminalDisplay) Proxy.newProxyInstance(TerminalDisplay.class.getClassLoader(),
      new Class<?>[]{TerminalDisplay.class}, (proxy, m, args) -> {
        Class<?> r = m.getReturnType();
        if (r == boolean.class) return false;
        if (r == int.class) return 0;
        if (r == long.class) return 0L;
        if (r == float.class) return 0f;
        if (r == double.class) return 0d;
        return null;
      });
  }

  @Test
  void textAfterALinkIsNotUnderlined() throws Exception {
    TerminalTextBuffer b = play("a" + link("https://a.fr") + "L" + link("") + "b");
    assertInstanceOf(HyperlinkStyle.class, b.getStyleAt(1, 0));
    assertFalse(b.getStyleAt(2, 0) instanceof HyperlinkStyle);
    assertEquals(b.getStyleAt(0, 0), b.getStyleAt(2, 0));
  }

  // b-20261125-liens-java : deux débuts de lien, une seule fin, et tout le texte restait souligné.
  @Test
  void twoLinkStartsAndOneEndLeaveNoUnderline() throws Exception {
    TerminalTextBuffer b = play("a" + link("https://a.fr") + "L" + link("https://b.fr") + "M" + link("") + "b"
      + ESC + "[0m" + "c");
    assertInstanceOf(HyperlinkStyle.class, b.getStyleAt(1, 0));
    assertInstanceOf(HyperlinkStyle.class, b.getStyleAt(2, 0));
    TextStyle after = b.getStyleAt(3, 0);
    assertFalse(after instanceof HyperlinkStyle, "texte après le lien encore souligné : " + after);
    assertEquals(b.getStyleAt(0, 0), after);
    assertFalse(b.getStyleAt(4, 0) instanceof HyperlinkStyle);
  }

  // Une couleur choisie dans le lien ne doit pas non plus laisser le style du lien après sa fin.
  @Test
  void aColorInsideTheLinkDoesNotSurviveItsEnd() throws Exception {
    TerminalTextBuffer b = play("a" + link("https://a.fr") + ESC + "[31mL" + link("") + "b");
    assertInstanceOf(HyperlinkStyle.class, b.getStyleAt(1, 0));
    assertFalse(b.getStyleAt(2, 0) instanceof HyperlinkStyle);
    assertEquals(b.getStyleAt(0, 0), b.getStyleAt(2, 0));
  }

  @Test
  void aLinkEndWithoutStartChangesNothing() throws Exception {
    TerminalTextBuffer b = play("a" + link("") + "b");
    assertEquals(b.getStyleAt(0, 0), b.getStyleAt(1, 0));
    assertFalse(b.getStyleAt(1, 0) instanceof HyperlinkStyle);
  }

  // Une vraie discussion Claude Code, sans fenêtre : Claude capture la souris (ESC[?1002h, format SGR).
  private static Term claude() throws Exception {
    Store.Session session = new Store.Session();
    session.kind = "claude";
    Term t = new Term(session, () -> Theme.of("sombre"), Store.Settings::new);
    play((Term.LinkTerminal) t.widget.getTerminal(), ESC + "[?1002h" + ESC + "[?1006h");
    return t;
  }

  // Ce que le programme reçoit de ces gestes de souris.
  private static String sent(Term t, MouseEvent... events) {
    StringBuilder sent = new StringBuilder();
    t.widget.getTerminal().setTerminalOutput(new TerminalOutputStream() {
      @Override
      public void sendBytes(byte[] bytes, boolean userInput) {
        sent.append(new String(bytes, StandardCharsets.UTF_8));
      }

      @Override
      public void sendString(String s, boolean userInput) {
        sent.append(s);
      }
    });
    MouseEventProcessingSettings settings = new MouseEventProcessingSettings(true, true, false);
    for (MouseEvent e : events) ((Term.LinkTerminal) t.widget.getTerminal()).onMouseEvent(3, 1, e, settings);
    return sent.toString();
  }

  private static final MouseEvent PRESS = new MouseEvent(MouseEvent.Type.PRESSED, MouseButtonCodes.LEFT, 0);
  private static final MouseEvent DRAG = new MouseEvent(MouseEvent.Type.DRAGGED, MouseButtonCodes.LEFT, 0);
  private static final MouseEvent RELEASE = new MouseEvent(MouseEvent.Type.RELEASED, MouseButtonCodes.LEFT, 0);
  private static final MouseEvent WHEEL = new MouseWheelEvent(MouseButtonCodes.SCROLLUP, 0, -1);

  // Recette Windows : dans Claude, un clic, un glisser et un relâcher doivent arriver à Claude Code, sinon sa sélection,
  // son copy on select et l'effacement du texte sélectionné dans la saisie ne marchent plus.
  @Test
  void inClaudeWithMouseTrackingClicksAndDragsGoToClaude() throws Exception {
    Term t = claude();
    assertEquals(ESC + "[<0;4;2M", sent(t, PRESS));
    assertEquals(ESC + "[<32;4;2M" + ESC + "[<0;4;2m", sent(t, DRAG, RELEASE));
    assertFalse(sent(t, WHEEL).isEmpty());
  }

  // Le panneau ne garde un geste pour sa propre sélection qu'avec Maj, quand Claude capture la souris (JediTerm, xterm.js).
  private static boolean local(Term t, int id, int modifiers) {
    Term.Panel panel = (Term.Panel) t.widget.getTerminalPanel();
    java.awt.event.MouseEvent e = id == java.awt.event.MouseEvent.MOUSE_WHEEL
      ? new java.awt.event.MouseWheelEvent(panel, id, 0, modifiers, 5, 5, 0, false, java.awt.event.MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, -1)
      : new java.awt.event.MouseEvent(panel, id, 0, modifiers, 5, 5, 1, false, java.awt.event.MouseEvent.BUTTON1);
    return panel.isLocalMouseAction(e);
  }

  @Test
  void inClaudeShiftDragSelectsInTheTerminalPlainDragDoesNot() throws Exception {
    Term t = claude();
    int drag = java.awt.event.MouseEvent.MOUSE_DRAGGED, press = java.awt.event.MouseEvent.MOUSE_PRESSED;
    assertFalse(local(t, press, 0));
    assertFalse(local(t, drag, 0));
    assertTrue(local(t, drag, InputEvent.SHIFT_DOWN_MASK));
    assertFalse(local(t, java.awt.event.MouseEvent.MOUSE_WHEEL, 0));
  }
}

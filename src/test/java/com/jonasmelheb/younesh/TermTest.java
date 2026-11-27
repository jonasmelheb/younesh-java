package com.jonasmelheb.younesh;

import com.jediterm.terminal.ArrayTerminalDataStream;
import com.jediterm.terminal.HyperlinkStyle;
import com.jediterm.terminal.TerminalDisplay;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.emulator.JediEmulator;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class TermTest {
  private static final String ESC = "\u001b";

  private static String link(String uri) {
    return ESC + "]8;;" + uri + ESC + "\\";
  }

  // Un écran sans fenêtre : la sortie passe par le vrai émulateur de JediTerm, puis on lit le style de chaque case.
  private static TerminalTextBuffer play(String out) throws Exception {
    StyleState style = new StyleState();
    TerminalTextBuffer buffer = new TerminalTextBuffer(80, 5, style);
    TerminalDisplay display = (TerminalDisplay) Proxy.newProxyInstance(TerminalDisplay.class.getClassLoader(),
      new Class<?>[]{TerminalDisplay.class}, (proxy, m, args) -> {
        Class<?> r = m.getReturnType();
        if (r == boolean.class) return false;
        if (r == int.class) return 0;
        if (r == long.class) return 0L;
        if (r == float.class) return 0f;
        if (r == double.class) return 0d;
        return null;
      });
    Term.LinkTerminal terminal = new Term.LinkTerminal(display, buffer, style);
    terminal.setUrlHyperlinkFilter(Term::links);
    JediEmulator emulator = new JediEmulator(new ArrayTerminalDataStream(out.toCharArray()), terminal);
    while (emulator.hasNext()) emulator.next();
    return buffer;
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
}

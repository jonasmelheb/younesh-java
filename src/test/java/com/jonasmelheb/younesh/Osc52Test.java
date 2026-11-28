package com.jonasmelheb.younesh;

import com.jediterm.terminal.ArrayTerminalDataStream;
import com.jediterm.terminal.HyperlinkStyle;
import com.jediterm.terminal.TerminalDataStream;
import com.jediterm.terminal.TerminalDisplay;
import com.jediterm.terminal.TerminalOutputStream;
import com.jediterm.terminal.TtyBasedArrayDataStream;
import com.jediterm.terminal.TtyConnector;
import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

// OSC 52 (presse-papiers), sans fenêtre : le vrai émulateur de JediTerm, la copie notée dans une liste.
class Osc52Test {
  private static final String ESC = "\u001b", BEL = "\u0007", ST = ESC + "\\";

  private static String b64(String text) {
    return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
  }

  private static String osc52(String data, String end) {
    return ESC + "]52;" + data + end;
  }

  // Ce qui reste à l'écran, ce qui a été copié et ce qui a été renvoyé au programme.
  private record Run(String screen, List<String> copied, String replied, TerminalTextBuffer buffer) {
  }

  private static Run run(TerminalDataStream stream) throws Exception {
    StyleState style = new StyleState();
    TerminalTextBuffer buffer = new TerminalTextBuffer(200, 5, style);
    Term.LinkTerminal terminal = new Term.LinkTerminal(display(), buffer, style);
    terminal.setUrlHyperlinkFilter(Term::links);
    StringBuilder replied = new StringBuilder();
    terminal.setTerminalOutput(new TerminalOutputStream() {
      @Override
      public void sendBytes(byte[] bytes, boolean userInput) {
        replied.append(new String(bytes, StandardCharsets.UTF_8));
      }

      @Override
      public void sendString(String s, boolean userInput) {
        replied.append(s);
      }
    });
    List<String> copied = new ArrayList<>();
    Osc52.Emulator emulator = new Osc52.Emulator(stream, terminal, copied::add);
    while (emulator.hasNext()) emulator.next();
    return new Run(buffer.getLine(0).getText().trim(), copied, replied.toString(), buffer);
  }

  private static Run run(String out) throws Exception {
    return run(new ArrayTerminalDataStream(out.toCharArray()));
  }

  // Le pty rend la sortie en plusieurs lectures, comme ConPTY : la séquence est coupée là où on le demande.
  private static Run runInReads(String... reads) throws Exception {
    Deque<String> left = new ArrayDeque<>(List.of(reads));
    TtyConnector tty = (TtyConnector) Proxy.newProxyInstance(TtyConnector.class.getClassLoader(), new Class<?>[]{TtyConnector.class},
      (proxy, m, args) -> switch (m.getName()) {
        case "read" -> {
          if (left.isEmpty()) yield -1;
          String chunk = left.poll();
          chunk.getChars(0, chunk.length(), (char[]) args[0], (Integer) args[1]);
          yield chunk.length();
        }
        case "isConnected", "ready" -> true;
        case "getName" -> "test";
        case "waitFor" -> 0;
        default -> m.getReturnType() == boolean.class ? false : null;
      });
    return run(new TtyBasedArrayDataStream(tty));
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

  // ---------- décodage ----------

  @Test
  void validBase64IsDecodedAsUtf8() {
    assertEquals("héllo ✳ « Claude »", Osc52.text("c;" + b64("héllo ✳ « Claude »")));
    assertEquals("a\nb", Osc52.text("c;" + b64("a\nb")));
  }

  @Test
  void targetCOrEmptyOnly() {
    assertEquals("x", Osc52.text("c;" + b64("x")));
    assertEquals("x", Osc52.text(";" + b64("x")));
    assertNull(Osc52.text("p;" + b64("x")));
    assertNull(Osc52.text("s;" + b64("x")));
    assertNull(Osc52.text("cp;" + b64("x")));
    // « c; » ou « ; » sans rien : rien à copier.
    assertNull(Osc52.text("c;"));
    assertNull(Osc52.text(";"));
  }

  @Test
  void readRequestIsIgnored() {
    assertNull(Osc52.text("c;?"));
    assertNull(Osc52.text(";?"));
  }

  @Test
  void invalidBase64OrUtf8IsIgnored() {
    assertNull(Osc52.text("c;a"));            // longueur impossible
    assertNull(Osc52.text("c;Zm9v=a"));       // « = » au milieu
    assertNull(Osc52.text("c;Zm9v!"));        // caractère hors base64
    assertNull(Osc52.text("c;" + Base64.getEncoder().encodeToString(new byte[]{(byte) 0xC3, 0x28})));   // UTF-8 invalide
    assertNull(Osc52.text("c;" + Base64.getEncoder().encodeToString(new byte[]{(byte) 0xFF})));
  }

  // ---------- dans le flux du terminal ----------

  @Test
  void belAndStEndTheSequenceAndTheTextAroundIsIntact() throws Exception {
    Run bel = run("avant" + osc52("c;" + b64("copié"), BEL) + "après");
    assertEquals(List.of("copié"), bel.copied());
    assertEquals("avantaprès", bel.screen());
    Run st = run("avant" + osc52(";" + b64("copié"), ST) + "après");
    assertEquals(List.of("copié"), st.copied());
    assertEquals("avantaprès", st.screen());
    Run c1 = run("a" + osc52("c;" + b64("x"), "\u009c") + "b");
    assertEquals(List.of("x"), c1.copied());
    assertEquals("ab", c1.screen());
  }

  @Test
  void readRequestGetsNoReplyAndCopiesNothing() throws Exception {
    Run r = run("a" + osc52("c;?", BEL) + "b" + osc52("c;?", ST) + "c");
    assertEquals(List.of(), r.copied());
    assertEquals("", r.replied());
    assertEquals("abc", r.screen());
  }

  @Test
  void invalidSequencesAreDroppedFromTheScreen() throws Exception {
    Run r = run("a" + osc52("c;!!!", BEL) + "b" + osc52("p;" + b64("x"), BEL) + "c"
      + osc52("c;" + Base64.getEncoder().encodeToString(new byte[]{(byte) 0xC3, 0x28}), ST) + "d");
    assertEquals(List.of(), r.copied());
    assertEquals("abcd", r.screen());
  }

  @Test
  void sequenceCutBetweenTwoReadsOfThePty() throws Exception {
    String seq = "avant" + osc52("c;" + b64("coupé en deux"), ST) + "après";
    for (int cut = 1; cut < seq.length(); cut++) {
      Run r = runInReads(seq.substring(0, cut), seq.substring(cut));
      assertEquals(List.of("coupé en deux"), r.copied(), "coupure à " + cut);
      assertEquals("avantaprès", r.screen(), "coupure à " + cut);
    }
    Run three = runInReads("a" + ESC, "]5", "2;c;" + b64("xyz").substring(0, 2), b64("xyz").substring(2) + ESC, "\\b");
    assertEquals(List.of("xyz"), three.copied());
    assertEquals("ab", three.screen());
  }

  @Test
  void tooLongSequenceIsIgnoredAndWhatFollowsIsIntact() throws Exception {
    String big = "A".repeat(Osc52.MAX + 4);
    Run r = run("a" + osc52("c;" + big, BEL) + "b" + osc52("c;" + b64("ok"), BEL) + "c");
    assertEquals(List.of("ok"), r.copied());
    assertEquals("abc", r.screen());
    // Juste à la limite : copié.
    String limit = b64("é".repeat(Osc52.MAX / 4 * 3 / 2 - 2));
    assertFalse(limit.length() > Osc52.MAX);
    assertEquals(1, run(osc52("c;" + limit, BEL)).copied().size());
  }

  // Les autres séquences repartent intactes à JediTerm : titre, lien OSC 8, couleurs, ESC seul.
  @Test
  void otherSequencesStillReachJediTerm() throws Exception {
    Run r = run("a" + ESC + "]8;;https://a.fr" + ST + "L" + ESC + "]8;;" + ST + "b"
      + ESC + "]0;titre" + BEL + ESC + "[31mc" + ESC + "[0m" + ESC + "]5x" + BEL + "d" + ESC + "]52x" + BEL + "e");
    assertInstanceOf(HyperlinkStyle.class, r.buffer().getStyleAt(1, 0));
    assertFalse(r.buffer().getStyleAt(2, 0) instanceof HyperlinkStyle);
    assertEquals(List.of(), r.copied());
    assertEquals("aLbcde", r.screen());
  }

  // Une séquence interrompue par une autre (ESC sans « \ ») : rien n'est copié, la suivante est bien traitée.
  @Test
  void escWithoutBackslashEndsTheSequenceAndTheNextOneIsKept() throws Exception {
    Run r = run("a" + ESC + "]52;c;" + b64("x") + ESC + "[31mb" + ESC + "[0mc");
    assertEquals(List.of(), r.copied());
    assertEquals("abc", r.screen());
    assertFalse(r.buffer().getStyleAt(1, 0).equals(r.buffer().getStyleAt(2, 0)));
  }

  // ---------- journal YOUNESH_PTY_LOG ----------

  private static String filtered(String... chunks) {
    Osc52.LogFilter f = new Osc52.LogFilter();
    StringBuilder out = new StringBuilder();
    for (String c : chunks) out.append(f.apply(c));
    return out.toString();
  }

  @Test
  void theLogNeverKeepsWhatIsCopied() {
    String secret = b64("mot de passe");
    assertEquals("a" + ESC + "]52;[presse-papiers]" + BEL + "b", filtered("a" + osc52("c;" + secret, BEL) + "b"));
    assertEquals("a" + ESC + "]52;[presse-papiers]" + ST + "b", filtered("a" + osc52("c;" + secret, ST) + "b"));
    String seq = "x" + osc52("c;" + secret, ST) + "y" + ESC + "[31mz";
    String expected = "x" + ESC + "]52;[presse-papiers]" + ST + "y" + ESC + "[31mz";
    for (int cut = 0; cut <= seq.length(); cut++) {
      String out = filtered(seq.substring(0, cut), seq.substring(cut));
      assertEquals(expected, out, "coupure à " + cut);
      assertFalse(out.contains(secret));
    }
    // Les autres séquences restent telles quelles.
    String other = "a" + ESC + "]8;;https://a.fr" + ST + "L" + ESC + "]0;t" + BEL + ESC + "]5x" + BEL;
    assertEquals(other, filtered(other));
    // Une séquence interrompue par une autre OSC 52.
    assertEquals(ESC + "]52;[presse-papiers]" + ESC + "]52;[presse-papiers]" + BEL + "b",
      filtered(ESC + "]52;c;" + secret + ESC + "]52;c;" + secret + BEL + "b"));
  }

  // Toutes les discussions (terminal, Claude, sandbox, SSH) lisent leur pty avec l'émulateur qui gère OSC 52.
  @Test
  void everyDiscussionUsesTheOsc52Emulator() throws Exception {
    TtyConnector tty = (TtyConnector) Proxy.newProxyInstance(TtyConnector.class.getClassLoader(), new Class<?>[]{TtyConnector.class},
      (proxy, m, args) -> m.getReturnType() == boolean.class ? false : m.getReturnType() == int.class ? -1 : null);
    for (String kind : List.of("shell", "claude", "sandbox", "ssh")) {
      Store.Session session = new Store.Session();
      session.kind = kind;
      Term t = new Term(session, () -> Theme.of("sombre"), Store.Settings::new);
      java.lang.reflect.Method create = t.widget.getClass().getDeclaredMethod("createTerminalStarter",
        com.jediterm.terminal.model.JediTerminal.class, TtyConnector.class);
      create.setAccessible(true);
      Object starter = create.invoke(t.widget, t.widget.getTerminal(), tty);
      java.lang.reflect.Field emulator = com.jediterm.terminal.TerminalStarter.class.getDeclaredField("myEmulator");
      emulator.setAccessible(true);
      assertInstanceOf(Osc52.Emulator.class, emulator.get(starter), kind);
    }
  }
}

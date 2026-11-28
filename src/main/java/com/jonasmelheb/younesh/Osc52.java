package com.jonasmelheb.younesh;

import com.jediterm.terminal.Terminal;
import com.jediterm.terminal.TerminalDataStream;
import com.jediterm.terminal.emulator.JediEmulator;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Une application peut remplir le presse-papiers (OSC 52, ESC ] 52 ; c ; <base64> BEL ou ST) : Claude Code le fait
// à chaque sélection à la souris et pour Ctrl+C sur une sélection. JediTerm 3.76 ne connaît pas cette séquence.
// Comme la version Electron (clipboardFromOsc) : écriture seule, cible « c » ou vide, base64 décodé en UTF-8 strict.
// Une demande de lecture (« ? ») est ignorée : Younesh ne renvoie jamais le presse-papiers au programme.
final class Osc52 {
  private Osc52() {
  }

  // Au plus 1 Mio de base64 (environ 750 Kio de texte) ; au-delà, la séquence est lue jusqu'au bout et ignorée.
  static final int MAX = 1 << 20;
  private static final char ESC = '\u001b', BEL = '\u0007', ST = '\u009c', CAN = '\u0018', SUB = '\u001a';
  private static final Pattern DATA = Pattern.compile("(c?);([A-Za-z0-9+/]+={0,2})");

  // Le texte à copier, d'après ce qui suit « 52; », ou null (autre cible, lecture, base64 ou UTF-8 invalide).
  static String text(String data) {
    Matcher m = DATA.matcher(data);
    if (!m.matches()) return null;
    try {
      byte[] bytes = Base64.getDecoder().decode(m.group(2));
      return StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString();
    } catch (IllegalArgumentException | CharacterCodingException e) {
      return null;
    }
  }

  // L'émulateur de JediTerm, qui retire OSC 52 du flux avant de le traiter : JediTerm ne voit jamais la séquence.
  // Il lit le flux du terminal (TtyBasedArrayDataStream) : une séquence coupée entre deux lectures du pty est attendue
  // jusqu'au bout. Tout le reste, ESC compris, repart tel quel à JediTerm.
  static final class Emulator extends JediEmulator {
    private static final String HEAD = "]52;";
    private final TerminalDataStream stream;
    private final Consumer<String> copy;

    Emulator(TerminalDataStream stream, Terminal terminal, Consumer<String> copy) {
      super(stream, terminal);
      this.stream = stream;
      this.copy = copy;
    }

    @Override
    public void processChar(char ch, Terminal terminal) throws IOException {
      if (ch == ESC && osc52()) return;
      super.processChar(ch, terminal);
    }

    // Juste après ESC : lit « ]52; » puis la séquence, ou remet ce qu'il a lu dans le flux et rend false.
    private boolean osc52() throws IOException {
      char[] read = new char[HEAD.length()];
      for (int n = 0; n < HEAD.length(); n++) {
        read[n] = stream.getChar();
        if (read[n] != HEAD.charAt(n)) {
          for (int i = n; i >= 0; i--) stream.pushChar(read[i]);
          return false;
        }
      }
      StringBuilder data = new StringBuilder();
      boolean tooLong = false;
      while (true) {
        char c = stream.getChar();
        if (c == BEL || c == ST) break;
        if (c == CAN || c == SUB) return true;   // séquence annulée
        if (c == ESC) {
          char next = stream.getChar();
          if (next != '\\') {
            // ESC sans « \ » : la séquence s'arrête là, et ce qui suit est une autre séquence, rendue à JediTerm.
            stream.pushChar(next);
            stream.pushChar(ESC);
            return true;
          }
          break;
        }
        if (data.length() < MAX) data.append(c);
        else tooLong = true;
      }
      if (!tooLong) {
        String text = text(data.toString());
        if (text != null) copy.accept(text);
      }
      return true;
    }
  }

  // YOUNESH_PTY_LOG : le journal brut du terminal ne garde pas ce qui est copié. Le contenu de chaque OSC 52 est
  // remplacé par « [presse-papiers] », même quand la séquence arrive coupée entre deux lectures.
  static final class LogFilter {
    private static final String HEAD = ESC + "]52;";
    private static final String HIDDEN = "[presse-papiers]";
    private final StringBuilder pending = new StringBuilder();   // début possible de « ESC ] 5 2 ; »
    private boolean inside, escInside;

    String apply(String chunk) {
      StringBuilder out = new StringBuilder();
      for (int i = 0; i < chunk.length(); i++) {
        char c = chunk.charAt(i);
        if (inside) {
          if (escInside) {
            escInside = false;
            inside = false;
            if (c == '\\') {
              out.append(ESC).append(c);
              continue;
            }
            pending.append(ESC);   // une autre séquence commence : elle est notée telle quelle (ou masquée si OSC 52)
            i--;
          } else if (c == ESC) {
            escInside = true;
          } else if (c == BEL || c == ST || c == CAN || c == SUB) {
            inside = false;
            out.append(c);
          }
          continue;
        }
        if (pending.length() > 0 || c == ESC) {
          if (c == HEAD.charAt(pending.length())) {
            pending.append(c);
            if (pending.length() == HEAD.length()) {
              out.append(pending).append(HIDDEN);
              pending.setLength(0);
              inside = true;
            }
            continue;
          }
          out.append(pending);
          pending.setLength(0);
          if (c == ESC) {
            pending.append(c);
            continue;
          }
        }
        out.append(c);
      }
      return out.toString();
    }
  }
}

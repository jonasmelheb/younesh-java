package com.jonasmelheb.younesh;

import com.jediterm.terminal.TerminalCopyPasteHandler;
import com.jediterm.terminal.TtyConnector;
import com.jediterm.terminal.ui.JediTermWidget;
import com.jediterm.terminal.ui.TerminalPanel;
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Signalé le 27/11 : après un collage, plus rien ne s'écrit dans Claude. Claude attend la fin du collage (ESC[201~).
class PasteTest {
  @Test
  void pasteMarksHideTheTextAndKeepTheMarkers() {
    assertEquals("[début] 11 caractères [fin]", Pty.pasteMarks("\u001b[200~commentaire\u001b[201~"));
    assertEquals("[début] 1 caractère", Pty.pasteMarks("\u001b[200~a"));
    assertEquals("2 caractères [fin]", Pty.pasteMarks("ab\u001b[201~"));
    assertNull(Pty.pasteMarks("motdepasse\r"));
  }

  // Le collage de JediTerm 3.76 (celui de Ctrl+V, Term.Settings) : début, texte et fin partent d'un seul écrit.
  @Test
  void jeditermSendsTheStartTheTextAndTheEndInOneWrite() throws Exception {
    List<String> writes = new CopyOnWriteArrayList<>();
    CountDownLatch written = new CountDownLatch(1);
    JediTermWidget widget = new JediTermWidget(80, 24, new DefaultSettingsProvider());
    widget.setTtyConnector(new TtyConnector() {
      private final CountDownLatch closed = new CountDownLatch(1);

      @Override
      public int read(char[] buf, int offset, int length) throws java.io.IOException {
        try {
          closed.await();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
        return -1;
      }

      @Override
      public void write(byte[] bytes) {
        writes.add(new String(bytes, StandardCharsets.UTF_8));
        written.countDown();
      }

      @Override
      public void write(String s) {
        write(s.getBytes(StandardCharsets.UTF_8));
      }

      @Override
      public boolean isConnected() {
        return closed.getCount() > 0;
      }

      @Override
      public int waitFor() {
        return 0;
      }

      @Override
      public boolean ready() {
        return false;
      }

      @Override
      public String getName() {
        return "test";
      }

      @Override
      public void close() {
        closed.countDown();
      }
    });
    widget.start();
    try {
      TerminalPanel panel = widget.getTerminalPanel();
      Field handler = TerminalPanel.class.getDeclaredField("myCopyPasteHandler");
      handler.setAccessible(true);
      handler.set(panel, new TerminalCopyPasteHandler() {
        @Override
        public void setContents(String text, boolean useSystemSelectionClipboardIfAvailable) {
        }

        @Override
        public String getContents(boolean useSystemSelectionClipboardIfAvailable) {
          return "commentaire";
        }
      });
      panel.setBracketedPasteMode(true);   // ESC[?2004h de Claude
      Method paste = TerminalPanel.class.getDeclaredMethod("pasteFromClipboard", boolean.class);
      paste.setAccessible(true);
      paste.invoke(panel, false);
      assertTrue(written.await(5, TimeUnit.SECONDS), "rien n'a été envoyé");
      assertEquals(List.of("\u001b[200~commentaire\u001b[201~"), writes);
      assertEquals("[début] 11 caractères [fin]", Pty.pasteMarks(writes.get(0)));
    } finally {
      widget.close();
    }
  }
}

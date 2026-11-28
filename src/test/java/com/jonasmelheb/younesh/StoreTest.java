package com.jonasmelheb.younesh;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Store range ses fichiers dans %APPDATA% s'il existe, sinon dans user.home : user.home pointe ici sur un
// dossier temporaire. Avec APPDATA (Windows), le test est sauté pour ne jamais toucher aux vrais réglages.
@DisabledIfEnvironmentVariable(named = "APPDATA", matches = ".+")
class StoreTest {
  @TempDir
  Path home;

  private String oldHome;

  @BeforeEach
  void useTempHome() {
    oldHome = System.getProperty("user.home");
    System.setProperty("user.home", home.toString());
  }

  @AfterEach
  void restoreHome() {
    System.setProperty("user.home", oldHome);
  }

  private void writeStore(String json) throws IOException {
    Files.createDirectories(Store.dir());
    Files.writeString(Store.file(), json, StandardCharsets.UTF_8);
  }

  @Test
  void filesLiveUnderUserHome() {
    assertEquals(home.resolve(".younesh-java").resolve("younesh.json"), Store.file());
  }

  @Test
  void firstLaunchSeedsAnExampleFolder() {
    Store s = Store.load();
    assertEquals(1, s.folders.size());
    assertEquals("Projets", s.folders.get(0).name);
    assertEquals(1, s.sessions.size());
    Store.Session t = s.sessions.get(0);
    assertEquals("Terminal", t.name);
    assertEquals(s.folders.get(0).id, t.folderId);
    assertEquals(t.id, s.activeId);
    assertFalse(Files.exists(Store.file()));
  }

  @Test
  void invalidJsonSeedsToo() throws IOException {
    writeStore("{ pas du json");
    assertEquals("Projets", Store.load().folders.get(0).name);
  }

  @Test
  void saveThenLoadKeepsEverything() {
    Store s = new Store();
    Store.Folder f = new Store.Folder();
    f.name = "Clients";
    f.color = "#ff6b6b";
    f.collapsed = true;
    s.folders.add(f);
    Store.Session ssh = new Store.Session();
    ssh.name = "prod";
    ssh.kind = "ssh";
    ssh.folderId = f.id;
    ssh.ssh = new Store.SshRef();
    ssh.ssh.host = "srv";
    ssh.ssh.port = "2222";
    Store.Session box = new Store.Session();
    box.kind = "sandbox";
    box.sbx = new Store.SbxRef("demo", true);
    box.sbx.talked = false;
    box.prefill = new Store.Prefill("claude update", true);
    s.sessions.addAll(List.of(ssh, box));
    Store.Tunnel t = new Store.Tunnel();
    t.sessionId = ssh.id;
    t.port = "8080";
    t.hostPort = "80";
    t.auto = true;
    s.tunnels.add(t);
    s.settings.theme = "clair";
    s.settings.fontSize = 16;
    s.settings.sbxDone.put("login", true);
    s.settings.sbxLastInstalls.add("tz");
    s.settings.sbx = Sbx.defaults();
    s.activeId = box.id;
    s.bounds = new int[]{1, 2, 300, 400};
    s.save();

    assertTrue(Files.exists(Store.file()));
    assertFalse(Files.exists(Store.dir().resolve("younesh.json.tmp")));

    Store r = Store.load();
    assertEquals("Clients", r.folders.get(0).name);
    assertTrue(r.folders.get(0).collapsed);
    assertEquals(f.id, r.folders.get(0).id);
    Store.Session rs = r.session(ssh.id);
    assertEquals("ssh", rs.kind);
    assertEquals("srv", rs.ssh.host);
    assertEquals("2222", rs.ssh.port);
    assertEquals("", rs.ssh.user);
    Store.Session rb = r.session(box.id);
    assertEquals("demo", rb.sbx.projet);
    assertTrue(rb.sbx.created);
    assertEquals(Boolean.FALSE, rb.sbx.talked);
    assertNull(rb.sbx.image);
    assertEquals("claude update", rb.prefill.text);
    assertTrue(rb.prefill.enter);
    assertEquals("8080", r.tunnels.get(0).port);
    assertTrue(r.tunnels.get(0).auto);
    assertEquals("clair", r.settings.theme);
    assertEquals(16, r.settings.fontSize);
    assertEquals(Map.of("login", true), r.settings.sbxDone);
    assertEquals(List.of("tz"), r.settings.sbxLastInstalls);
    assertEquals("sbx rm {projet}", r.settings.sbx.cli.remove);
    assertEquals(box.id, r.activeId);
    assertEquals(List.of(1, 2, 300, 400), List.of(r.bounds[0], r.bounds[1], r.bounds[2], r.bounds[3]));
  }

  @Test
  void missingFieldsGetDefaults() throws IOException {
    writeStore("{\"sessions\": [{\"id\": \"s1\", \"name\": \"x\"}]}");
    Store s = Store.load();
    assertEquals(List.of(), s.folders);
    assertEquals("shell", s.session("s1").kind);
    assertEquals("sombre", s.settings.theme);
    assertEquals(14, s.settings.fontSize);
    assertTrue(s.settings.restore);
    assertTrue(s.settings.autoUpdate);
    assertFalse(s.settings.ssh);
  }

  @Test
  void nullListsAreReplaced() throws IOException {
    writeStore("{\"folders\": null, \"sessions\": null, \"tunnels\": null, \"settings\": {\"sbxLastInstalls\": null, \"sbxDone\": null}}");
    Store s = Store.load();
    assertNotNull(s.folders);
    assertNotNull(s.sessions);
    assertNotNull(s.tunnels);
    assertNotNull(s.settings.sbxLastInstalls);
    assertNotNull(s.settings.sbxDone);
    writeStore("{\"settings\": null}");
    assertNotNull(Store.load().settings);
  }

  @Test
  void folderAndSessionLookup() {
    Store s = Store.load();
    assertSame(s.folders.get(0), s.folder(s.folders.get(0).id));
    assertSame(s.sessions.get(0), s.session(s.sessions.get(0).id));
    assertNull(s.folder("inconnu"));
    assertNull(s.session("inconnu"));
  }

  @Test
  void buffersRoundTrip() {
    assertEquals(Map.of(), Buffers.load());
    Buffers.save(Map.of("s1", "\u001b[1;31mrouge\u001b[0m\r\nligne", "s2", "é"));
    assertEquals(Map.of("s1", "\u001b[1;31mrouge\u001b[0m\r\nligne", "s2", "é"), Buffers.load());
  }

  @Test
  void unreadableBuffersAreEmpty() throws IOException {
    Files.createDirectories(Store.dir());
    Files.writeString(Store.dir().resolve("buffers.json"), "[1, 2]");
    assertEquals(Map.of(), Buffers.load());
  }

  // Younesh quitté juste après « Lancer » : la commande qui attendait ses secrets n'est pas retapée au relancement.
  @Test
  void secretPrefillDoesNotSurviveARestart() throws IOException {
    writeStore("""
      {"sessions": [
        {"id": "a", "name": "Préparation du poste (sbx)", "helper": "Préparation du poste (sbx)",
         "prefill": {"text": "try { sbx login $env:T } finally { Remove-Item Env:T }", "enter": true, "secret": true}},
        {"id": "b", "name": "Commandes sbx", "helper": "Commandes sbx", "prefill": {"text": "sbx rm demo", "enter": false}}
      ]}""");
    Store s = Store.load();
    assertNull(s.session("a").prefill);
    assertEquals("sbx rm demo", s.session("b").prefill.text);
  }
}

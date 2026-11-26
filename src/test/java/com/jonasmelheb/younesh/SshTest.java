package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshTest {
  private static Store.SshRef ref(String user, String host, String port) {
    Store.SshRef c = new Store.SshRef();
    c.user = user;
    c.host = host;
    c.port = port;
    return c;
  }

  private static Store.Tunnel tunnel(String type, String port, String host, String hostPort) {
    Store.Tunnel t = new Store.Tunnel();
    t.type = type;
    t.port = port;
    t.host = host;
    t.hostPort = hostPort;
    return t;
  }

  // ---------- connexions ----------

  @Test
  void targetAndLabel() {
    assertEquals("srv", Ssh.target(ref("", "srv", "")));
    assertEquals("moi@srv", Ssh.target(ref("moi", "srv", "2222")));
    assertEquals("moi@srv:2222", Ssh.label(ref("moi", "srv", "2222")));
    assertEquals("srv", Ssh.label(ref(" ", "srv", " ")));
  }

  @Test
  void splitArgsHandlesQuotes() {
    assertEquals(List.of("-A", "-o", "Cle=valeur avec espaces", "-o", "X=y z"), Ssh.splitArgs("-A  -o \"Cle=valeur avec espaces\" -o 'X=y z'"));
    assertEquals(List.of(), Ssh.splitArgs(null));
    assertEquals(List.of(), Ssh.splitArgs("   "));
  }

  @Test
  void argsPutTheServerLastAfterDoubleDash() {
    Store.SshRef c = ref("moi", "srv", "2222");
    c.identity = "~/.ssh/id";
    c.jump = "bastion";
    c.options = "-A";
    assertEquals(List.of("-p", "2222", "-i", "~/.ssh/id", "-J", "bastion", "-A", "-N", "--", "moi@srv"), Ssh.args(c, List.of("-N")));
    assertEquals(List.of("--", "srv"), Ssh.args(ref("", "srv", ""), List.of()));
  }

  @Test
  void commandLineQuotesArgumentsWithSpaces() {
    Store.SshRef c = ref("moi", "srv", "2222");
    c.identity = "C:\\Users\\Moi\\My Key";
    assertEquals("ssh -p 2222 -i \"C:\\Users\\Moi\\My Key\" moi@srv", Ssh.commandLine(c));
  }

  @Test
  void commandLineUsesApostrophesForArgumentsWithQuotes() {
    Store.SshRef c = ref("", "h", "");
    c.options = "-o 'RemoteCommand=echo \"hi\"'";
    assertEquals("ssh -o 'RemoteCommand=echo \"hi\"' h", Ssh.commandLine(c));
    c.options = "-o X=l'a\"b";
    assertEquals("ssh -o 'X=l'\\''a\"b' h", Ssh.commandLine(c));
  }

  @Test
  void readSplitsUserAndPortPastedInTheHost() {
    Store.SshRef c = Ssh.read(" ", " moi@srv:2222 ", "", " key ", " jump ", " -A ");
    assertEquals("moi", c.user);
    assertEquals("srv", c.host);
    assertEquals("2222", c.port);
    assertEquals("key", c.identity);
    assertEquals("jump", c.jump);
    assertEquals("-A", c.options);
  }

  @Test
  void readKeepsExplicitUserAndPort() {
    Store.SshRef c = Ssh.read("toi", "moi@srv", "22", "", "", "");
    assertEquals("toi", c.user);
    assertEquals("moi@srv", c.host);
    c = Ssh.read("", "srv:2222", "22", "", "", "");
    assertEquals("srv:2222", c.host);
    assertEquals("22", c.port);
  }

  @Test
  void problemValidatesHostUserAndPort() {
    assertEquals("Indique l'adresse du serveur.", Ssh.problem(ref("", "", "")));
    String bad = "L'adresse et l'utilisateur ne peuvent pas contenir d'espace ni commencer par un tiret.";
    assertEquals(bad, Ssh.problem(ref("", "-oProxyCommand=x", "")));
    assertEquals(bad, Ssh.problem(ref("", "a b", "")));
    assertEquals(bad, Ssh.problem(ref("a@b", "srv", "")));
    String port = "Le port doit être un nombre entre 1 et 65535.";
    assertEquals(port, Ssh.problem(ref("", "srv", "0")));
    assertEquals(port, Ssh.problem(ref("", "srv", "65536")));
    assertEquals(port, Ssh.problem(ref("", "srv", "22a")));
    assertNull(Ssh.problem(ref("moi", "srv", "65535")));
    assertNull(Ssh.problem(ref("", "srv", "")));
  }

  // ---------- ~/.ssh/config ----------

  @Test
  void parseConfigReadsHostsAndTheirSettings() {
    String text = String.join("\r\n",
      "# commentaire",
      "Host *",
      "  User global",
      "Host web web2",
      "  HostName 10.0.0.1",
      "  # Port 22",
      "  User deploy",
      "  User ignored",
      "  Port=2222",
      "Host db?",
      "  User x",
      "Match host foo",
      "  User m",
      "Host \"quoted\"",
      "  IdentityFile \"~/.ssh/my key\"");
    List<Ssh.HostEntry> hosts = Ssh.parseConfig(text);

    assertEquals(List.of("web", "web2", "quoted"), hosts.stream().map(Ssh.HostEntry::alias).toList());
    assertEquals(Map.of("hostname", "10.0.0.1", "user", "deploy", "port", "2222"), hosts.get(0).props());
    assertSame(hosts.get(0).props(), hosts.get(1).props());
    assertEquals(Map.of("identityfile", "~/.ssh/my key"), hosts.get(2).props());
  }

  @Test
  void parseConfigIgnoresSettingsBeforeTheFirstHost() {
    assertEquals(List.of(), Ssh.parseConfig("User moi\nPort 22\n"));
  }

  // ---------- tunnels ----------

  @Test
  void specForEachTunnelType() {
    assertEquals(List.of("-L", "8080:localhost:80"), Ssh.spec(tunnel("L", "8080", "", "80")));
    assertEquals(List.of("-R", "9000:db:5432"), Ssh.spec(tunnel("R", "9000", "db", "5432")));
    assertEquals(List.of("-D", "1080"), Ssh.spec(tunnel("D", "1080", "ignored", "")));
  }

  @Test
  void extraAddsTheTunnelOptionsThenTheSpec() {
    List<String> e = Ssh.extra(tunnel("L", "8080", "localhost", "80"));
    assertEquals(List.of("-N", "-T", "-o", "ExitOnForwardFailure=yes", "-o", "ServerAliveInterval=15",
      "-o", "ServerAliveCountMax=3", "-o", "LogLevel=VERBOSE", "-L", "8080:localhost:80"), e);
  }

  @Test
  void nameDescribesTheTunnelUnlessNamed() {
    assertEquals("Local 8080 → localhost:80", Ssh.name(tunnel("L", "8080", "", "80")));
    assertEquals("Distant 9000 → db:5432", Ssh.name(tunnel("R", "9000", "db", "5432")));
    assertEquals("SOCKS 1080", Ssh.name(tunnel("D", "1080", "", "")));
    Store.Tunnel t = tunnel("L", "8080", "", "80");
    t.name = "Base";
    assertEquals("Base", Ssh.name(t));
  }

  @Test
  void textNamesTheServer() {
    Store store = new Store();
    Store.Session s = new Store.Session();
    s.name = "prod";
    store.sessions.add(s);
    Store.Tunnel l = tunnel("L", "8080", "db", "5432");
    l.sessionId = s.id;
    assertEquals("localhost:8080 sur ce PC → db:5432 vu depuis prod", Ssh.text(store, l));
    Store.Tunnel r = tunnel("R", "9000", "", "80");
    r.sessionId = s.id;
    assertEquals("Port 9000 de prod → localhost:80 vu depuis ce PC", Ssh.text(store, r));
    Store.Tunnel d = tunnel("D", "1080", "", "");
    d.sessionId = "inconnue";
    assertEquals("Proxy SOCKS sur ce PC (localhost:1080), via serveur supprimé", Ssh.text(store, d));
  }

  @Test
  void ofFiltersTunnelsBySession() {
    Store store = new Store();
    Store.Tunnel a = tunnel("L", "1", "", "1"), b = tunnel("L", "2", "", "2");
    a.sessionId = "s1";
    b.sessionId = "s2";
    store.tunnels.addAll(List.of(a, b));
    assertEquals(List.of(a), Ssh.of(store, "s1"));
  }

  @Test
  void troubleWhenATunnelIsInError() {
    Store store = new Store();
    Store.Tunnel t = tunnel("L", "8080", "", "80");
    store.tunnels.add(t);
    assertFalse(Ssh.trouble(store));
    Ssh.rt(t.id).status = "error";
    assertTrue(Ssh.trouble(store));
    Ssh.rt(t.id).status = "on";
    assertFalse(Ssh.trouble(store));
    assertEquals(1, Ssh.openCount(store, null));
  }

  @Test
  void tunnelProblemValidatesPortsAndDestination() {
    assertEquals("Le port doit être un nombre entre 1 et 65535.", Ssh.tunnelProblem(tunnel("L", "0", "", "80")));
    assertEquals("Indique le port de destination (entre 1 et 65535).", Ssh.tunnelProblem(tunnel("L", "8080", "localhost", "")));
    String dest = "La destination doit être un nom ou une adresse, sans espace ni « : ».";
    assertEquals(dest, Ssh.tunnelProblem(tunnel("L", "8080", "a b", "80")));
    assertEquals(dest, Ssh.tunnelProblem(tunnel("R", "8080", "::1", "80")));
    assertNull(Ssh.tunnelProblem(tunnel("D", "1080", "", "")));
    assertNull(Ssh.tunnelProblem(tunnel("L", "8080", "localhost", "80")));
  }

  // ---------- sortie de ssh ----------

  @Test
  void plainTextRemovesEscapeSequences() {
    assertEquals("rouge", Ssh.plainText("\u001b[31mrouge\u001b[0m"));
    assertEquals("texte", Ssh.plainText("\u001b]0;titre\u0007texte"));
    assertEquals("a b", Ssh.plainText("a\u001b[5Cb"));
    assertEquals("a\nb", Ssh.plainText("a\u001b[2;1Hb"));
  }

  @Test
  void failureRecognizesKnownErrors() {
    Store.Tunnel t = tunnel("L", "8080", "", "80");
    Ssh.Failure f = Ssh.failure("user@srv: Permission denied (publickey).", t, 255);
    assertTrue(f.fatal());
    assertEquals("Connexion refusée : mot de passe ou clé incorrects.", f.message());

    f = Ssh.failure("bind [127.0.0.1]:8080: Address already in use", t, 255);
    assertTrue(f.fatal());
    assertTrue(f.message().startsWith("Le port 8080 est déjà pris"), f.message());

    assertTrue(Ssh.failure("@@@ WARNING: REMOTE HOST IDENTIFICATION HAS CHANGED! @@@", t, 255).fatal());

    f = Ssh.failure("ssh: Could not resolve hostname srv: Name or service not known", t, 255);
    assertFalse(f.fatal());
    assertEquals("Adresse du serveur inconnue (ou pas de réseau).", f.message());

    f = Ssh.failure("ssh: connect to host srv port 22: Connection timed out", t, 255);
    assertFalse(f.fatal());
    assertEquals("Serveur injoignable ou connexion perdue.", f.message());
  }

  @Test
  void failureFallsBackToTheLastMeaningfulLine() {
    Store.Tunnel t = tunnel("L", "8080", "", "80");
    assertEquals(new Ssh.Failure(false, "erreur inattendue"), Ssh.failure("debug1: x\r\nerreur inattendue\r\nAuthenticated to srv\r\n", t, 1));
    assertEquals(new Ssh.Failure(false, "ssh s'est arrêté (code 255)."), Ssh.failure("", t, 255));
    assertEquals(200, Ssh.failure("x".repeat(300), t, 1).message().length());
  }
}

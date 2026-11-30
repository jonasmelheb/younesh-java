package com.jonasmelheb.younesh;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Les commandes sbx d'une sandbox déjà créée, pour la fenêtre « Sandbox <projet> » (SbxWindow) : règles réseau,
// ports, secret, détails, arrêt (docs.docker.com/reference/cli/sbx, lue le 30/11).
//
// Pourquoi elles ne sont pas dans la couche « cli » de la configuration (Sbx.Config) : « cli » contient des lignes
// tapées dans un shell, avec des variables ({projet}, {dossier}). Celles-ci partent sans shell, en tableau d'arguments
// (ProcessBuilder), pour qu'aucun texte saisi ne puisse être lu comme du shell ; et chaque champ est vérifié avant.
// Elles sont toutes ici, et seulement ici : si une nouvelle version de sbx change leur forme, c'est ce fichier qu'on
// adapte. Seule exception, « secret set » : sbx demande lui-même la valeur, la commande est donc tapée dans un terminal.
final class SbxCommands {
  private SbxCommands() {
  }

  static final String MISSING = "sbx est introuvable sur ce PC : installe-le avec « Préparer le poste ».";
  static final int TIMEOUT = 30;   // secondes
  static final List<String> METHODS = List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "ANY");
  static final List<String> PROTOCOLS = List.of("tcp", "udp");
  // Les services de « sbx secret set » (doc du 30/11).
  static final List<String> SERVICES = List.of("anthropic", "copilot", "cursor", "devin", "droid", "github", "google", "groq",
    "mistral", "nebius", "openai", "openrouter", "xai");

  // ---------- Arguments (sans « sbx » devant) ----------

  // Les règles qui s'appliquent à la sandbox, en JSON ; en texte (avec RULE_ID) si le JSON n'est pas compris.
  static List<String> policyList(String projet) {
    return List.of("policy", "ls", projet, "--json");
  }

  static List<String> policyListText(String projet) {
    return List.of("policy", "ls", projet, "--wide");
  }

  // Autoriser ou bloquer des adresses. projet null : la règle vaut pour toutes les sandboxes.
  // Les champs doivent avoir passé ruleProblem.
  static List<String> policyAdd(boolean allow, String resources, String projet, String methods, String path, String protocol) {
    List<String> a = new ArrayList<>(List.of("policy", allow ? "allow" : "deny", "network"));
    if (projet != null) {
      a.add("--sandbox");
      a.add(projet);
    }
    a.add(String.join(",", items(resources)));
    if (!blank(methods)) {
      a.add("--method");
      a.add(String.join(",", items(methods).stream().map(m -> m.toUpperCase(Locale.ROOT)).toList()));
    }
    if (!blank(path)) {
      a.add("--path");
      a.add(path.trim());
    }
    if (!blank(protocol)) {
      a.add("--protocol");
      a.add(String.join(",", items(protocol).stream().map(p -> p.toLowerCase(Locale.ROOT)).toList()));
    }
    return a;
  }

  // Retire une règle de la liste par son id (celui de « policy ls --json », un UUID pour une règle ajoutée à la main),
  // comme la version Electron : par adresse, avec -f, sbx pourrait emporter une autre règle sur la même adresse, et une
  // commande par adresse pourrait laisser une règle à moitié retirée. Portée : --sandbox <projet>, ou rien pour une
  // règle globale. null si la règle ne se retire pas d'ici (voir Rule.removable).
  static List<String> policyRemove(String projet, Rule r) {
    if (!r.removable(projet)) return null;
    List<String> a = new ArrayList<>(List.of("policy", "rm", "network"));
    if (!r.global()) {
      a.add("--sandbox");
      a.add(projet);
    }
    a.addAll(List.of("--id", r.id(), "-f"));
    return a;
  }

  // Retrait manuel, seulement quand la liste de sbx n'a pas pu être lue : une seule adresse, de cette sandbox
  // (--resource avec plusieurs adresses n'est pas documenté). L'adresse doit avoir passé resourceProblem.
  static List<String> policyRemoveResource(String projet, String resource) {
    return List.of("policy", "rm", "network", "--sandbox", projet, "--resource", resource.trim(), "-f");
  }

  static List<String> portList(String projet) {
    return List.of("port", "ls", projet, "--json");
  }

  static List<String> portListText(String projet) {
    return List.of("port", "ls", projet);
  }

  static List<String> portPublish(String projet, String spec) {
    return List.of("port", "publish", projet, spec.trim());
  }

  static List<String> portUnpublish(String projet, String spec) {
    return List.of("port", "unpublish", projet, spec.trim());
  }

  static List<String> inspect(String projet) {
    return List.of("inspect", projet);
  }

  static List<String> stop(String projet) {
    return List.of("stop", projet);
  }

  // sbx demande la valeur lui-même : la commande est tapée dans un terminal de Younesh, qui ne voit jamais le secret.
  // Le service vient de la liste, le nom de la sandbox a passé projetProblem : rien à mettre entre guillemets.
  static List<String> secretSet(String service, String projet) {
    return List.of("secret", "set", service, "--sandbox", projet);
  }

  static String secretLine(String service, String projet) {
    return "sbx " + String.join(" ", secretSet(service, projet));
  }

  // ---------- Vérification des champs (null : accepté, sinon le message) ----------

  private static final Pattern PROJET = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]*");
  private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\u2028\\u2029\\u200b-\\u200f\\ufeff]");
  private static final Pattern QUOTES = Pattern.compile("[\"'`«»“”‘’]");
  private static final Pattern PORT = Pattern.compile("(?:(?:(\\d{1,3}(?:\\.\\d{1,3}){3}):)?(\\d{1,5}):)?(\\d{1,5})(?:/(tcp|udp))?");

  static String projetProblem(String projet) {
    if (blank(projet)) return "Cette discussion n'a pas de sandbox connue.";
    if (!PROJET.matcher(projet).matches()) return "Le nom de la sandbox « " + projet + " » contient des caractères inattendus : commande refusée.";
    return null;
  }

  // Une règle réseau : les adresses, puis les options (méthodes, chemin, protocole), chacune facultative.
  static String ruleProblem(String resources, String methods, String path, String protocol) {
    String p = resourcesProblem(resources);
    if (p == null) p = methodsProblem(methods);
    if (p == null) p = pathProblem(path);
    if (p == null) p = protocolProblem(protocol);
    return p;
  }

  static String resourcesProblem(String text) {
    if (blank(text)) return "Indique au moins une adresse, par exemple api.example.com.";
    for (String raw : text.split(",", -1)) {
      // Avant trim() : il retirerait aussi un caractère de contrôle en fin d'adresse.
      if (CONTROL.matcher(raw).find()) return "« " + visible(raw.strip()) + " » contient un caractère invisible : adresse refusée.";
      String x = raw.trim();
      if (x.isEmpty()) return "Une adresse est vide : retire la virgule en trop.";
      if (x.chars().anyMatch(Character::isWhitespace)) return "« " + x + " » contient un espace : sépare les adresses par des virgules.";
      if (QUOTES.matcher(x).find()) return "« " + x + " » contient un guillemet : écris l'adresse sans guillemets.";
      if (x.equals("*")) return "« * » seul n'est pas accepté par sbx : écris ** pour tout, ou *.example.com pour un domaine.";
      if (x.startsWith("-")) return "« " + x + " » commence par un tiret : adresse refusée.";
    }
    return null;
  }

  static String methodsProblem(String text) {
    if (blank(text)) return null;
    for (String m : text.split(",", -1)) {
      String x = m.trim().toUpperCase(Locale.ROOT);
      if (!METHODS.contains(x)) return "Méthode « " + visible(m.trim()) + " » inconnue : GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS ou ANY, séparées par des virgules.";
    }
    return null;
  }

  static String pathProblem(String text) {
    if (blank(text)) return null;
    String x = text.trim();
    if (!x.startsWith("/")) return "Le chemin doit commencer par « / », par exemple /v1/**.";
    if (CONTROL.matcher(text).find() || QUOTES.matcher(x).find() || x.chars().anyMatch(Character::isWhitespace))
      return "Le chemin ne doit contenir ni espace, ni guillemet, ni caractère invisible.";
    return null;
  }

  static String protocolProblem(String text) {
    if (blank(text)) return null;
    for (String p : text.split(",", -1)) {
      if (!PROTOCOLS.contains(p.trim().toLowerCase(Locale.ROOT))) return "Protocole « " + visible(p.trim()) + " » inconnu : tcp ou udp.";
    }
    return null;
  }

  // [[IP_HÔTE:]PORT_HÔTE:]PORT_SANDBOX[/PROTOCOLE], chaque port de 1 à 65535.
  static String portProblem(String spec) {
    String msg = "Port invalide. Formes acceptées : 3000, 8080:3000 ou 127.0.0.1:8080:3000, avec /tcp ou /udp à la fin si besoin.";
    if (blank(spec)) return msg;
    Matcher m = PORT.matcher(spec.trim());
    if (!m.matches()) return msg;
    if (m.group(1) != null) for (String octet : m.group(1).split("\\.")) if (Integer.parseInt(octet) > 255) return msg;
    for (int g = 2; g <= 3; g++) {
      if (m.group(g) == null) continue;
      int port = Integer.parseInt(m.group(g));
      if (port < 1 || port > 65535) return "Le port " + port + " n'existe pas : de 1 à 65535.";
    }
    return null;
  }

  static String serviceProblem(String service) {
    return SERVICES.contains(service) ? null : "Service inconnu pour sbx : " + visible(String.valueOf(service)) + ".";
  }

  // Une seule adresse (retrait manuel) : mêmes règles que pour l'ajout, sans virgule.
  static String resourceProblem(String text) {
    if (text != null && text.contains(",")) return "Une seule adresse à la fois.";
    return resourcesProblem(text);
  }

  // L'id d'une règle lu dans la sortie de sbx, avant de le lui renvoyer : liste blanche, comme la version Electron.
  // Pas de tiret au début (sbx le lirait comme une option), ni espace, guillemet ou caractère invisible.
  private static final Pattern RULE_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}");

  static boolean ruleId(String id) {
    return id != null && RULE_ID.matcher(id).matches();
  }

  // ---------- Lecture défensive des sorties ----------

  // Une règle, telle que « sbx policy ls <sandbox> --json » la donne (sbx 0.54) : id (UUID pour une règle ajoutée à la
  // main, sinon un nom comme default-deny-all ou kit:<sandbox>), portée (global ou sandbox:<nom>), type (network,
  // filesystem:read…), décision (allow, deny ; vide si sbx ne le dit pas), adresses (séparées par des virgules),
  // provenance.created_via (added : ajoutée à la main ; provisioned : kit) et le reste en détail (actions, méthodes…).
  record Rule(String id, String resource, String decision, String scope, String type, String createdVia, String detail) {
    Rule(String id, String resource, String decision, String detail) {
      this(id, resource, decision, "", "", "", detail);
    }

    // Sans type, on la suppose réseau : les anciennes sorties n'avaient que des règles réseau. sbx 0.54 donne le type
    // « http » à une règle réseau qui a une méthode ou un chemin (--method, --path).
    boolean network() {
      String t = type.toLowerCase(Locale.ROOT);
      return t.isEmpty() || t.startsWith("network") || t.equals("http");
    }

    // Portée globale (« global », comme la version Electron : aussi « all » ou « * »).
    boolean global() {
      return scope.equalsIgnoreCase("global") || scope.equalsIgnoreCase("all") || scope.equals("*");
    }

    // De cette sandbox : portée « sandbox:<projet> », ou aucune (sbx ne l'a pas dit, c'est la sandbox demandée).
    boolean of(String projet) {
      return scope.isEmpty() || scope.equalsIgnoreCase("sandbox:" + projet) || scope.equalsIgnoreCase(projet);
    }

    // Seules les règles ajoutées à la main, avec un id utilisable, se retirent, et seulement dans une portée connue
    // (globale ou cette sandbox) : jamais default-*, kit:*, une règle de kit (provisioned), ni celle d'une autre
    // sandbox, qui partirait avec la mauvaise portée.
    boolean removable(String projet) {
      String i = id == null ? "" : id.toLowerCase(Locale.ROOT);
      return "added".equalsIgnoreCase(createdVia) && ruleId(id) && !i.startsWith("default-") && !i.startsWith("kit:")
        && (global() || of(projet));
    }

    List<String> resources() {
      return items(resource);
    }
  }

  // Un port publié : spec, à redonner tel quel à « sbx port unpublish », et ce qu'on affiche.
  record Port(String spec, String label) {
  }

  private static final List<String> RESOURCE_KEYS = List.of("resource", "resources", "host", "hosts", "domain", "domains",
    "pattern", "patterns", "destination", "destinations", "target", "address", "addresses");
  private static final List<String> ID_KEYS = List.of("ruleid", "id");
  private static final List<String> DECISION_KEYS = List.of("decision", "action", "effect", "verdict", "mode");
  private static final List<String> SCOPE_KEYS = List.of("scope", "appliesto", "sandbox");
  private static final List<String> TYPE_KEYS = List.of("type", "kind", "resourcetype");
  private static final List<String> DETAIL_KEYS = List.of("actions", "action", "method", "methods", "path", "paths",
    "protocol", "protocols", "port", "ports");

  // Les règles de « sbx policy ls --json » : une liste, une liste emballée dans un objet ({ "rules": […] }), ou des
  // politiques qui contiennent leurs règles. Une règle est un objet qui nomme une adresse ; sa décision peut venir de
  // l'objet qui l'entoure (« allow »: […]). null si la sortie n'est pas comprise : la fenêtre montre alors le texte brut.
  static List<Rule> rules(String json) {
    JsonElement root = parse(json);
    if (root == null || !(root.isJsonArray() || root.isJsonObject())) return null;
    List<Rule> out = new ArrayList<>();
    collectRules(root, "", out, 0);
    if (out.isEmpty()) return hasItems(root) ? null : List.of();
    return out;
  }

  private static void collectRules(JsonElement el, String decision, List<Rule> out, int depth) {
    if (depth > 8 || el == null) return;
    if (el.isJsonArray()) {
      for (JsonElement it : el.getAsJsonArray()) {
        String text = text(it);
        // Une simple liste d'adresses n'est une règle que sous une décision connue (« allow »: ["a.com"]).
        if (it.isJsonPrimitive() && !text.isEmpty() && !decision.isEmpty()) out.add(new Rule(null, text, decision, ""));
        else collectRules(it, decision, out, depth + 1);
      }
      return;
    }
    if (!el.isJsonObject()) return;
    Map<String, JsonElement> o = keys(el.getAsJsonObject());
    String own = decisionOf(first(o, DECISION_KEYS));
    if (!own.isEmpty()) decision = own;
    String resource = first(o, RESOURCE_KEYS);
    if (!resource.isEmpty()) {
      List<String> detail = new ArrayList<>();
      for (String k : DETAIL_KEYS) {
        String v = text(o.get(k));
        if (!v.isEmpty() && !detail.contains(v)) detail.add(v);
      }
      // Règle HTTP de sbx 0.54 : le chemin est dans http_targets [{ host, path }].
      JsonElement targets = o.get("httptargets");
      if (targets != null && targets.isJsonArray()) {
        for (JsonElement t : targets.getAsJsonArray()) {
          String path = t.isJsonObject() ? first(keys(t.getAsJsonObject()), List.of("path")) : "";
          if (!path.isEmpty() && !detail.contains(path)) detail.add(path);
        }
      }
      String id = first(o, ID_KEYS);
      // provenance.created_via, ou created_via directement dans la règle.
      String via = first(o, List.of("createdvia"));
      JsonElement prov = o.get("provenance");
      if (via.isEmpty() && prov != null && prov.isJsonObject()) via = first(keys(prov.getAsJsonObject()), List.of("createdvia", "via"));
      String type = first(o, TYPE_KEYS);
      // « action »: "allow" sert de décision ; ailleurs (net:connect:tcp) c'est un détail.
      detail.removeIf(v -> !decisionOf(v).isEmpty());
      out.add(new Rule(id.isEmpty() ? null : id, resource, decision, first(o, SCOPE_KEYS), decisionOf(type).isEmpty() ? type : "",
        via, String.join(" · ", detail)));
      return;
    }
    for (Map.Entry<String, JsonElement> e : o.entrySet()) {
      String fromKey = decisionOf(e.getKey());
      collectRules(e.getValue(), fromKey.isEmpty() ? decision : fromKey, out, depth + 1);
    }
  }

  private static final List<String> SANDBOX_PORT_KEYS = List.of("sandboxport", "containerport", "targetport", "guestport",
    "internalport", "privateport");
  private static final List<String> HOST_PORT_KEYS = List.of("hostport", "publishedport", "publicport", "externalport", "published");
  private static final List<String> HOST_IP_KEYS = List.of("hostip", "ip", "bindaddress", "address", "host");
  private static final List<String> SPEC_KEYS = List.of("spec", "mapping", "binding", "port");

  // Les ports de « sbx port ls --json », lus de la même façon : liste, liste emballée ou objets imbriqués.
  static List<Port> ports(String json) {
    JsonElement root = parse(json);
    if (root == null || !(root.isJsonArray() || root.isJsonObject())) return null;
    List<Port> out = new ArrayList<>();
    collectPorts(root, out, 0);
    if (out.isEmpty()) return hasItems(root) ? null : List.of();
    return out;
  }

  private static void collectPorts(JsonElement el, List<Port> out, int depth) {
    if (depth > 8 || el == null) return;
    if (el.isJsonArray()) {
      for (JsonElement it : el.getAsJsonArray()) {
        String text = text(it);
        if (it.isJsonPrimitive() && portProblem(text) == null) out.add(new Port(text, text));
        else collectPorts(it, out, depth + 1);
      }
      return;
    }
    if (!el.isJsonObject()) return;
    Map<String, JsonElement> o = keys(el.getAsJsonObject());
    String sandbox = first(o, SANDBOX_PORT_KEYS), host = first(o, HOST_PORT_KEYS), ip = first(o, HOST_IP_KEYS);
    String proto = first(o, List.of("protocol", "proto")).toLowerCase(Locale.ROOT);
    String spec = null;
    if (!sandbox.isEmpty()) {
      spec = (host.isEmpty() ? "" : (ip.isEmpty() || ip.equals("0.0.0.0") || ip.equals("::") ? "" : ip + ":") + host + ":") + sandbox
        + (PROTOCOLS.contains(proto) ? "/" + proto : "");
    } else {
      String given = first(o, SPEC_KEYS);
      if (portProblem(given) == null) spec = given;
    }
    if (spec != null && portProblem(spec) == null) {
      String url = first(o, List.of("url"));
      out.add(new Port(spec, url.isEmpty() ? spec : spec + "  ·  " + url));
      return;
    }
    for (JsonElement v : o.values()) collectPorts(v, out, depth + 1);
  }

  private static JsonElement parse(String json) {
    if (blank(json)) return null;
    try {
      return JsonParser.parseString(json.trim());
    } catch (JsonParseException | IllegalStateException e) {
      return null;
    }
  }

  // Les clés en minuscules, sans _ ni - : rule_id, ruleId et RULE_ID se lisent pareil.
  private static Map<String, JsonElement> keys(JsonObject o) {
    Map<String, JsonElement> m = new LinkedHashMap<>();
    for (Map.Entry<String, JsonElement> e : o.entrySet()) m.putIfAbsent(e.getKey().toLowerCase(Locale.ROOT).replaceAll("[_\\-\\s]", ""), e.getValue());
    return m;
  }

  private static String first(Map<String, JsonElement> o, List<String> names) {
    for (String n : names) {
      String v = text(o.get(n));
      if (!v.isEmpty()) return v;
    }
    return "";
  }

  // Une chaîne, un nombre, ou une liste de chaînes et de nombres (jointe par des virgules) ; sinon vide.
  private static String text(JsonElement e) {
    if (e == null || e.isJsonNull()) return "";
    if (e.isJsonPrimitive()) {
      JsonPrimitive p = e.getAsJsonPrimitive();
      return p.isString() || p.isNumber() ? p.getAsString().trim() : "";
    }
    if (e.isJsonArray()) {
      List<String> parts = new ArrayList<>();
      for (JsonElement x : e.getAsJsonArray()) {
        if (!x.isJsonPrimitive()) return "";
        String v = text(x);
        if (!v.isEmpty()) parts.add(v);
      }
      return String.join(",", parts);
    }
    return "";
  }

  private static String decisionOf(String v) {
    String x = v == null ? "" : v.trim().toLowerCase(Locale.ROOT);
    if (x.equals("allow") || x.equals("allowed") || x.equals("permit") || x.equals("allowlist")) return "allow";
    if (x.equals("deny") || x.equals("denied") || x.equals("block") || x.equals("blocked") || x.equals("reject") || x.equals("denylist")) return "deny";
    return "";
  }

  private static boolean hasItems(JsonElement e) {
    if (e == null) return false;
    if (e.isJsonArray()) {
      JsonArray a = e.getAsJsonArray();
      return !a.isEmpty();
    }
    if (e.isJsonObject()) {
      for (JsonElement v : e.getAsJsonObject().asMap().values()) if (hasItems(v)) return true;
    }
    return false;
  }

  // ---------- Exécution ----------

  // Ce que sbx a répondu : code de sortie, sortie et erreur, telles quelles.
  record Result(List<String> args, int code, String out, String err) {
    boolean ok() {
      return code == 0;
    }

    // Pour la fenêtre : la commande, puis la sortie et l'erreur de sbx, sans les codes de couleur.
    String shown() {
      StringBuilder b = new StringBuilder("$ sbx ").append(String.join(" ", args)).append('\n');
      String o = plain(out).strip(), e = plain(err).strip();
      if (!o.isEmpty()) b.append(o).append('\n');
      if (!e.isEmpty()) b.append(e).append('\n');
      if (!ok()) b.append("(code ").append(code).append(")\n");
      else if (o.isEmpty() && e.isEmpty()) b.append("(fait)\n");
      return b.toString();
    }
  }

  private static final Pattern ANSI = Pattern.compile("\u001b\\[[0-9;?]*[A-Za-z]|\u001b\\][^\u0007\u001b]*(?:\u0007|\u001b\\\\)");

  static String plain(String s) {
    return s == null ? "" : ANSI.matcher(s).replaceAll("").replace("\r\n", "\n");
  }

  // Lance sbx avec ces arguments, sans shell, entrée fermée, 30 s au plus. Hors EDT : peut attendre.
  static Result run(List<String> args) throws IOException {
    Map<String, String> env = Pty.freshEnv();
    List<String> cmd = new ArrayList<>();
    cmd.add(Pty.which(env, "sbx"));
    cmd.addAll(args);
    ProcessBuilder pb = new ProcessBuilder(cmd);
    pb.environment().clear();
    pb.environment().putAll(env);
    Process p;
    try {
      p = pb.start();
    } catch (IOException e) {
      throw new IOException(MISSING);
    }
    try {
      p.getOutputStream().close();
    } catch (IOException ignored) {
    }
    CompletableFuture<String> out = CompletableFuture.supplyAsync(() -> read(p.getInputStream()));
    CompletableFuture<String> err = CompletableFuture.supplyAsync(() -> read(p.getErrorStream()));
    try {
      if (!p.waitFor(TIMEOUT, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        throw new IOException("sbx ne répond pas.");
      }
    } catch (InterruptedException e) {
      p.destroyForcibly();
      Thread.currentThread().interrupt();
      throw new IOException("Commande sbx interrompue.");
    }
    return new Result(List.copyOf(args), p.exitValue(), out.join(), err.join());
  }

  private static String read(InputStream in) {
    try (in) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      return "";
    }
  }

  private static List<String> items(String text) {
    List<String> out = new ArrayList<>();
    for (String x : text.split(",")) if (!x.isBlank()) out.add(x.trim());
    return out;
  }

  private static boolean blank(String s) {
    return s == null || s.isBlank();
  }

  // Un caractère invisible montré sous la forme \\uXXXX dans le message, pour qu'on le voie.
  private static String visible(String s) {
    StringBuilder b = new StringBuilder();
    s.codePoints().forEach(c -> {
      if (Character.isISOControl(c) || CONTROL.matcher(new String(Character.toChars(c))).matches()) b.append(String.format("\\u%04x", c));
      else b.appendCodePoint(c);
    });
    return b.toString();
  }
}

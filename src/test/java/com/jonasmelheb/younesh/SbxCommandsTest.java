package com.jonasmelheb.younesh;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Aucun sbx n'est lancé : seuls les arguments, la vérification des champs et la lecture des sorties sont testés.
class SbxCommandsTest {
  @Test
  void allowForThisSandbox() {
    assertEquals(List.of("policy", "allow", "network", "--sandbox", "demo", "api.example.com,*.example.org"),
      SbxCommands.policyAdd(true, " api.example.com , *.example.org ", "demo", "", "", ""));
  }

  @Test
  void denyForAllSandboxesWithOptions() {
    assertEquals(List.of("policy", "deny", "network", "**.example.com", "--method", "GET,POST", "--path", "/v1/**", "--protocol", "tcp"),
      SbxCommands.policyAdd(false, "**.example.com", null, "get, Post", " /v1/** ", "TCP"));
  }

  @Test
  void listCommands() {
    assertEquals(List.of("policy", "ls", "demo", "--json"), SbxCommands.policyList("demo"));
    assertEquals(List.of("policy", "ls", "demo", "--wide"), SbxCommands.policyListText("demo"));
    assertEquals(List.of("port", "ls", "demo", "--json"), SbxCommands.portList("demo"));
    assertEquals(List.of("port", "ls", "demo"), SbxCommands.portListText("demo"));
  }

  @Test
  void portsInspectStopAndSecret() {
    assertEquals(List.of("port", "publish", "demo", "8080:3000"), SbxCommands.portPublish("demo", " 8080:3000 "));
    assertEquals(List.of("port", "unpublish", "demo", "127.0.0.1:8080:3000/tcp"), SbxCommands.portUnpublish("demo", "127.0.0.1:8080:3000/tcp"));
    assertEquals(List.of("inspect", "demo"), SbxCommands.inspect("demo"));
    assertEquals(List.of("stop", "demo"), SbxCommands.stop("demo"));
    assertEquals(List.of("secret", "set", "github", "--sandbox", "demo"), SbxCommands.secretSet("github", "demo"));
    assertEquals("sbx secret set github --sandbox demo", SbxCommands.secretLine("github", "demo"));
  }

  private static SbxCommands.Rule rule(String id, String resources, String scope, String via) {
    return new SbxCommands.Rule(id, resources, "allow", scope, "network", via, "");
  }

  @Test
  void removeByIdWithTheRuleScope() {
    SbxCommands.Rule here = rule("0b6f5a8e-1111-4222-8333-944455556666", "api.example.com,cdn.example.com", "sandbox:demo", "added");
    assertEquals(List.of("policy", "rm", "network", "--sandbox", "demo", "--id", "0b6f5a8e-1111-4222-8333-944455556666", "-f"),
      SbxCommands.policyRemove("demo", here));
    // Sans portée : la sandbox demandée.
    assertEquals(List.of("policy", "rm", "network", "--sandbox", "demo", "--id", "r-1", "-f"), SbxCommands.policyRemove("demo", rule("r-1", "a.example.com", "", "added")));
    // Règle globale : sans --sandbox.
    SbxCommands.Rule global = rule("0b6f5a8e-1111-4222-8333-944455556667", "*.example.org", "global", "added");
    assertEquals(List.of("policy", "rm", "network", "--id", "0b6f5a8e-1111-4222-8333-944455556667", "-f"), SbxCommands.policyRemove("demo", global));
  }

  @Test
  void manualRemoveTakesOneCheckedAddress() {
    assertEquals(List.of("policy", "rm", "network", "--sandbox", "demo", "--resource", "api.example.com", "-f"),
      SbxCommands.policyRemoveResource("demo", " api.example.com "));
    assertNull(SbxCommands.resourceProblem("*.example.org"));
    assertNotNull(SbxCommands.resourceProblem("a.example.com,b.example.com"));
    assertNotNull(SbxCommands.resourceProblem("a.example.com\""));
    assertNotNull(SbxCommands.resourceProblem("*"));
    assertNotNull(SbxCommands.resourceProblem(""));
  }

  @Test
  void onlyRulesAddedByHandWithAUsableIdAndAKnownScopeAreRemoved() {
    assertFalse(rule("default-deny-all", "**", "global", "added").removable("demo"));
    assertFalse(rule("kit:demo", "api.example.com", "sandbox:demo", "added").removable("demo"));
    assertFalse(rule("0b6f", "api.example.com", "sandbox:demo", "provisioned").removable("demo"));
    assertFalse(rule("0b6f", "api.example.com", "sandbox:demo", "").removable("demo"));
    assertNull(SbxCommands.policyRemove("demo", rule("default-ai-services", "api.example.com", "global", "")));
    // Id absent ou suspect : rien n'est renvoyé à sbx.
    assertNull(SbxCommands.policyRemove("demo", rule(null, "api.example.com", "sandbox:demo", "added")));
    for (String bad : List.of("--all", "-x", "a b", "a\"b", "a\u0007", "", "x".repeat(129)))
      assertFalse(rule(bad, "api.example.com", "sandbox:demo", "added").removable("demo"), bad);
    // Règle d'une autre sandbox : elle partirait avec la mauvaise portée.
    SbxCommands.Rule other = rule("0b6f5a8e-1111-4222-8333-944455556668", "api.example.com", "sandbox:autre", "added");
    assertFalse(other.removable("demo"));
    assertFalse(other.global());
    assertFalse(other.of("demo"));
    assertNull(SbxCommands.policyRemove("demo", other));
  }

  @Test
  void resourcesRefused() {
    assertNotNull(SbxCommands.resourcesProblem(""));
    assertNotNull(SbxCommands.resourcesProblem("api.example.com,"));
    assertNotNull(SbxCommands.resourcesProblem("api example.com"));
    assertNotNull(SbxCommands.resourcesProblem("\"api.example.com\""));
    assertNotNull(SbxCommands.resourcesProblem("api.example.com'"));
    assertNotNull(SbxCommands.resourcesProblem("api.example.com\u0007"));
    assertNotNull(SbxCommands.resourcesProblem("api.example.com​"));
    assertNotNull(SbxCommands.resourcesProblem("*"));
    assertNotNull(SbxCommands.resourcesProblem("a.example.com, *"));
    assertNotNull(SbxCommands.resourcesProblem("--sandbox"));
  }

  @Test
  void resourcesAccepted() {
    assertNull(SbxCommands.resourcesProblem("api.example.com, *.example.org"));
    assertNull(SbxCommands.resourcesProblem("**"));
    assertNull(SbxCommands.resourcesProblem("**.example.com,example.com:443,10.0.0.0/8,192.0.2.1"));
  }

  @Test
  void optionsChecked() {
    assertNull(SbxCommands.methodsProblem(""));
    assertNull(SbxCommands.methodsProblem("get, POST,any"));
    assertNotNull(SbxCommands.methodsProblem("FETCH"));
    assertNotNull(SbxCommands.methodsProblem("GET,"));
    assertNull(SbxCommands.pathProblem("/v1/**"));
    assertNotNull(SbxCommands.pathProblem("v1/**"));
    assertNotNull(SbxCommands.pathProblem("/v1 /x"));
    assertNotNull(SbxCommands.pathProblem("/v1/\"x\""));
    assertNotNull(SbxCommands.pathProblem("/v1/\u0000"));
    assertNull(SbxCommands.protocolProblem("tcp,udp"));
    assertNotNull(SbxCommands.protocolProblem("icmp"));
    assertNotNull(SbxCommands.ruleProblem("api.example.com", "", "nope", ""));
    assertNull(SbxCommands.ruleProblem("api.example.com", "GET", "/x", "tcp"));
  }

  @Test
  void portSpecs() {
    for (String ok : List.of("3000", "8080:3000", "127.0.0.1:8080:3000", "3000/udp", "0.0.0.0:80:8080/tcp")) assertNull(SbxCommands.portProblem(ok), ok);
    for (String bad : List.of("", "abc", "0", "70000", "8080:", ":3000", "300.0.0.1:80:80", "80:80/icmp", "1.2.3:80:80", "8080 3000", "-p 80"))
      assertNotNull(SbxCommands.portProblem(bad), bad);
  }

  @Test
  void sandboxNameAndService() {
    assertNull(SbxCommands.projetProblem("mon-projet_2.1"));
    assertNotNull(SbxCommands.projetProblem("-x"));
    assertNotNull(SbxCommands.projetProblem("a b"));
    assertNotNull(SbxCommands.projetProblem("a;b"));
    assertNotNull(SbxCommands.projetProblem(null));
    assertNull(SbxCommands.serviceProblem("openai"));
    assertNotNull(SbxCommands.serviceProblem("openai --token x"));
  }

  // La forme relevée avec sbx 0.54 : { "rules": [ … ] }, règles globales comprises, et des règles qui ne sont pas réseau.
  private static final String RULES = """
    { "rules": [
      { "id": "0b6f5a8e-1111-4222-8333-944455556666", "scope": "sandbox:demo", "type": "network", "decision": "allow",
        "resources": ["api.example.com", "*.example.org"], "origin": "local", "provenance": { "created_via": "added" },
        "actions": ["net:connect:tcp"], "source": "sandboxes" },
      { "id": "kit:demo", "scope": "sandbox:demo", "type": "network", "decision": "allow", "resources": ["registry.example.com"],
        "origin": "scoped", "provenance": { "created_via": "provisioned" } },
      { "id": "default-deny-all", "scope": "global", "type": "network", "decision": "deny", "resources": ["**"] },
      { "id": "default-workspace", "scope": "global", "type": "filesystem:read", "decision": "allow", "resources": ["/workspace"] }
    ] }""";

  @Test
  void readsRulesWrappedInAnObject() {
    List<SbxCommands.Rule> rules = SbxCommands.rules(RULES);
    assertNotNull(rules);
    assertEquals(4, rules.size());
    SbxCommands.Rule added = rules.get(0);
    assertEquals("0b6f5a8e-1111-4222-8333-944455556666", added.id());
    assertEquals(List.of("api.example.com", "*.example.org"), added.resources());
    assertEquals("allow", added.decision());
    assertTrue(added.of("demo"));
    assertFalse(added.global());
    assertEquals("added", added.createdVia());
    assertTrue(added.removable("demo"));
    assertEquals("net:connect:tcp", added.detail());
    assertFalse(rules.get(1).removable("demo"));
    SbxCommands.Rule deny = rules.get(2);
    assertEquals("deny", deny.decision());
    assertTrue(deny.global());
    assertFalse(deny.removable("demo"));
    assertFalse(rules.get(3).network());
  }

  // Règles et port exacts relevés sur le PC (sbx 0.54.1) : le type est dans « resource_type ».
  @Test
  void readsResourceTypeAndThePortOfSbx054() {
    List<SbxCommands.Rule> rules = SbxCommands.rules("""
      { "rules": [
        { "id": "default-fs-read-allow-all", "name": "default-fs-read-allow-all", "policy_id": "local-policy", "scope": "global",
          "applies_to": "all", "resource_type": "filesystem:read", "decision": "allow", "resources": ["**"], "origin": "local",
          "layer": "local", "status": "active", "editable": false, "provenance": { "created_via": "default" }, "actions": ["fs:mount:read"] },
        { "id": "default-fs-write-allow-all", "scope": "global", "resource_type": "filesystem:write", "decision": "allow", "resources": ["**"] },
        { "id": "0b6f5a8e-1111-4222-8333-944455556666", "scope": "sandbox:demo", "resource_type": "network", "decision": "allow",
          "resources": ["api.example.com"], "provenance": { "created_via": "added" } }
      ] }""");
    assertNotNull(rules);
    assertEquals(List.of(false, false, true), rules.stream().map(SbxCommands.Rule::network).toList());
    assertEquals(List.of("127.0.0.1:60000:18080"), SbxCommands.ports(
      "[{\"host_ip\":\"127.0.0.1\",\"host_port\":60000,\"sandbox_port\":18080,\"protocol\":\"tcp4\"}]").stream().map(SbxCommands.Port::spec).toList());
  }

  // Règle HTTP exacte relevée sur le PC (sbx 0.54.1), avec un id ajouté : bloquer example.org, GET, /v1/**.
  @Test
  void anHttpRuleIsANetworkRule() {
    List<SbxCommands.Rule> rules = SbxCommands.rules("""
      { "rules": [ { "id": "7c1d2e3f-4a5b-4c6d-8e7f-0a1b2c3d4e5f", "scope": "sandbox:demo", "resource_type": "http",
        "decision": "deny", "resources": ["example.org"], "methods": ["GET"],
        "http_targets": [ { "host": "example.org", "path": "/v1/**" } ], "status": "active", "provenance": { "created_via": "added" } } ] }""");
    assertNotNull(rules);
    SbxCommands.Rule r = rules.get(0);
    assertTrue(r.network());
    assertTrue(r.removable("demo"));
    assertEquals("deny", r.decision());
    assertEquals("GET · /v1/**", r.detail());
  }

  @Test
  void readsAPlainListWithOtherKeyNames() {
    List<SbxCommands.Rule> rules = SbxCommands.rules("""
      [ { "RULE_ID": "r1", "Decision": "Deny", "Resource": "ads.example.com", "Methods": ["GET"] },
        { "ruleId": "r2", "action": "allow", "hosts": "a.example.com,b.example.com" } ]""");
    assertNotNull(rules);
    assertEquals(2, rules.size());
    assertEquals("r1", rules.get(0).id());
    assertEquals("deny", rules.get(0).decision());
    assertEquals("GET", rules.get(0).detail());
    assertEquals(List.of("a.example.com", "b.example.com"), rules.get(1).resources());
    assertEquals("allow", rules.get(1).decision());
  }

  @Test
  void readsDecisionFromTheSurroundingKey() {
    List<SbxCommands.Rule> rules = SbxCommands.rules("{ \"allow\": [\"api.example.com\"], \"deny\": [\"ads.example.com\"] }");
    assertNotNull(rules);
    assertEquals("allow", rules.get(0).decision());
    assertEquals("deny", rules.get(1).decision());
  }

  @Test
  void emptyAndUnknownRuleOutputs() {
    assertEquals(List.of(), SbxCommands.rules("[]"));
    assertEquals(List.of(), SbxCommands.rules("{ \"rules\": [] }"));
    // Pas compris : la fenêtre affiche la sortie texte de « sbx policy ls <projet> --wide ».
    assertNull(SbxCommands.rules("POLICY  RULE  RULE_ID\nlocal   allow abc"));
    assertNull(SbxCommands.rules("[{ \"name\": \"x\", \"count\": 3 }]"));
    assertNull(SbxCommands.rules("\"texte\""));
    assertNull(SbxCommands.rules(""));
  }

  @Test
  void readsPorts() {
    assertEquals(List.of(), SbxCommands.ports("[]"));
    List<SbxCommands.Port> ports = SbxCommands.ports("""
      [ { "host_ip": "127.0.0.1", "host_port": 8080, "sandbox_port": 3000, "protocol": "tcp" },
        { "hostPort": "5173", "containerPort": "5173" },
        { "spec": "9000:9000/udp" } ]""");
    assertNotNull(ports);
    assertEquals(List.of("127.0.0.1:8080:3000/tcp", "5173:5173", "9000:9000/udp"), ports.stream().map(SbxCommands.Port::spec).toList());
    assertEquals(List.of(new SbxCommands.Port("4000", "4000")), SbxCommands.ports("{ \"ports\": [ { \"sandboxPort\": 4000, \"host_ip\": \"0.0.0.0\" } ] }"));
    assertNull(SbxCommands.ports("No published ports"));
    assertNull(SbxCommands.ports("[{ \"name\": \"x\" }]"));
  }

  @Test
  void shownOutputKeepsSbxTextAndDropsColors() {
    SbxCommands.Result r = new SbxCommands.Result(List.of("stop", "demo"), 1, "", "\u001b[31mError: sandbox not found\u001b[0m\r\n");
    assertEquals("$ sbx stop demo\nError: sandbox not found\n(code 1)\n", r.shown());
    assertEquals("$ sbx stop demo\n(fait)\n", new SbxCommands.Result(List.of("stop", "demo"), 0, "", "").shown());
  }
}

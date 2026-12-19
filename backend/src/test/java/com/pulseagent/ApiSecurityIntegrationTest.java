package com.pulseagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ApiSecurityIntegrationTest {

    static final ObjectMapper M = new ObjectMapper();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        String dir = "target/test-data-" + UUID.randomUUID();
        r.add("app.knowledge.data-dir", () -> dir);
        r.add("app.knowledge.dir", () -> "../knowledge");
        r.add("app.platform.signup", () -> "open");
        r.add("app.platform.encryption-key", () -> "integration-test-encryption-key-0123456789");
        r.add("app.security.session-secret", () -> "integration-test-session-secret-0123456789");
        r.add("app.security.admin-key-sha256", () -> "");
        r.add("app.security.ingest-key-sha256", () -> "");
        r.add("app.llm.api-key", () -> "");
        r.add("app.limits.login-per-minute", () -> "1000");
        r.add("app.limits.ai-per-minute", () -> "1000");
        r.add("app.google.client-id", () -> "test-client.apps.googleusercontent.com");
        r.add("app.google.client-secret", () -> "test-secret");
        r.add("app.billing.admins", () -> "admin@example.com");
        r.add("app.billing.upi-id", () -> "pulseagent@okbank");
    }

    @Autowired MockMvc mvc;
    @Autowired com.pulseagent.tenant.UserService users;
    @Autowired com.pulseagent.billing.UsageService usage;

    Cookie alice;
    Cookie bob;
    String aliceAdminKey;
    String aliceIngestKey;

    @BeforeAll
    void setUp() throws Exception {
        alice = signup("alice@example.com", "Alice Corp");
        bob = signup("bob@example.com", "Bob Corp");
        // Alice's team needs more than the Free plan's single member for the invite tests.
        usage.setPlan(wsOf(alice), com.pulseagent.billing.Plan.TEAM, 30);
        aliceAdminKey = createKey(alice, "{\"name\":\"ci\",\"scope\":\"admin\"}");
        aliceIngestKey = createKey(alice, "{\"name\":\"app\",\"scope\":\"ingest\"}");
    }

    Cookie signup(String email, String ws) throws Exception {
        var res = mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"correct horse battery staple\",\"workspaceName\":\"" + ws + "\"}"))
                .andExpect(status().isOk())
                .andExpect(cookie().httpOnly("pa_session", true))
                .andExpect(cookie().secure("pa_session", true))
                .andExpect(header().string("Set-Cookie", containsString("SameSite=Strict")))
                .andReturn();
        return res.getResponse().getCookie("pa_session");
    }

    String wsOf(Cookie who) throws Exception {
        return M.readTree(mvc.perform(get("/api/auth/me").cookie(who)).andReturn().getResponse().getContentAsString()).path("workspaceId").asText();
    }

    String createKey(Cookie who, String body) throws Exception {
        var res = mvc.perform(w(post("/api/admin/keys"), who).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        return M.readTree(res.getResponse().getContentAsString()).path("key").asText();
    }

    static MockHttpServletRequestBuilder w(MockHttpServletRequestBuilder b, Cookie c) {
        return b.cookie(c).header("X-Requested-With", "pulseagent");
    }

    @Test
    void passwordChangeChecksCurrentPasswordAndSignsOutOtherSessions() throws Exception {
        Cookie first = signup("dave@example.com", "Dave Corp");
        String login = "{\"email\":\"dave@example.com\",\"password\":\"%s\"}";
        Cookie second = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(login.formatted("correct horse battery staple"))).andExpect(status().isOk()).andReturn().getResponse().getCookie("pa_session");
        Thread.sleep(1100); // sessions issued in an earlier second than the change are the ones signed out

        String body = "{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}";
        mvc.perform(w(post("/api/auth/password"), second).contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted("wrong password here", "a brand new passphrase 7"))).andExpect(status().isBadRequest());
        mvc.perform(w(post("/api/auth/password"), second).contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted("correct horse battery staple", "short"))).andExpect(status().isBadRequest());
        // Without the CSRF header the cookie is not accepted for a state-changing request.
        mvc.perform(post("/api/auth/password").cookie(second).contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted("correct horse battery staple", "a brand new passphrase 7"))).andExpect(status().isUnauthorized());

        var changed = mvc.perform(w(post("/api/auth/password"), second).contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted("correct horse battery staple", "a brand new passphrase 7")))
                .andExpect(status().isOk()).andExpect(cookie().httpOnly("pa_session", true)).andReturn();
        Cookie fresh = changed.getResponse().getCookie("pa_session");

        mvc.perform(get("/api/auth/me").cookie(first)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(second)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(fresh)).andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(login.formatted("correct horse battery staple")))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(login.formatted("a brand new passphrase 7")))
                .andExpect(status().isOk());

        // API keys have no password to change.
        String adminKey = createKey(fresh, "{\"name\":\"ci\",\"scope\":\"admin\"}");
        mvc.perform(post("/api/auth/password").header("X-API-Key", adminKey).contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted("a brand new passphrase 7", "another new passphrase 8"))).andExpect(status().isForbidden());
        String audit = mvc.perform(get("/api/admin/audit").cookie(fresh)).andReturn().getResponse().getContentAsString();
        assertThat(audit).contains("password.changed");
    }

    @Test
    void googleLoginStartsWithPkceAndRejectsForgedCallbacks() throws Exception {
        assertThat(mvc.perform(get("/api/auth/config")).andReturn().getResponse().getContentAsString()).contains("\"google\":true");
        var start = mvc.perform(get("/api/auth/google/start")).andExpect(status().isFound())
                .andExpect(cookie().httpOnly("pa_oauth", true))
                .andExpect(header().string("Set-Cookie", containsString("SameSite=Lax")))
                .andExpect(header().string("Set-Cookie", containsString("Path=/api/auth/google")))
                .andReturn().getResponse();
        String location = start.getHeader("Location");
        assertThat(location).startsWith("https://accounts.google.com/o/oauth2/v2/auth?")
                .contains("client_id=test-client.apps.googleusercontent.com", "code_challenge_method=S256", "code_challenge=", "state=", "nonce=",
                        "redirect_uri=http%3A%2F%2F127.0.0.1%3A8080%2Fapi%2Fauth%2Fgoogle%2Fcallback", "scope=openid+email+profile");
        Cookie flow = start.getCookie("pa_oauth");
        // Wrong state, or no flow cookie at all: refused before anything is sent to Google, and no session is issued.
        for (var req : java.util.List.of(get("/api/auth/google/callback").param("code", "c").param("state", "forged").cookie(flow),
                get("/api/auth/google/callback").param("code", "c").param("state", "forged"))) {
            var res = mvc.perform(req).andExpect(status().isFound()).andReturn().getResponse();
            assertThat(res.getHeader("Location")).endsWith("/?auth_error=expired#/login");
            assertThat(res.getCookie("pa_session")).isNull();
        }
        mvc.perform(get("/api/auth/google/callback").param("error", "access_denied")).andExpect(status().isFound())
                .andExpect(header().string("Location", containsString("auth_error=denied")));
    }

    @Test
    void googleIdentityLinksToExistingAccountAndCannotBeHijacked() throws Exception {
        signup("erin@example.com", "Erin Corp");
        String linked = users.loginWithGoogle("1001", "Erin@Example.com", null, null);
        assertThat(users.loginWithGoogle("1001", "erin@example.com", null, null)).isEqualTo(linked);
        assertThat(users.hasPassword(linked)).isTrue();
        // The same email with a different Google account must not take over the linked account.
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> users.loginWithGoogle("2002", "erin@example.com", null, null));
        // A brand-new Google user (open sign-up in tests) gets an account without a usable password.
        String fresh = users.loginWithGoogle("3003", "frank@example.com", "Frank's workspace", null);
        assertThat(users.hasPassword(fresh)).isFalse();
        assertThat(users.firstWorkspace(fresh)).isPresent();
    }

    @Test
    void freePlanLimitsMembersAndInvestigations() throws Exception {
        Cookie gina = signup("gina@example.com", "Gina Corp");
        JsonNode bill = M.readTree(mvc.perform(get("/api/billing").cookie(gina)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(bill.path("plan").path("id").asText()).isEqualTo("free");
        assertThat(bill.path("plans").size()).isEqualTo(3);
        assertThat(bill.path("upi").path("id").asText()).isEqualTo("pulseagent@okbank");
        // Free allows one member: no invites.
        mvc.perform(w(post("/api/admin/invites"), gina).contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"MEMBER\"}"))
                .andExpect(status().isBadRequest());
        // Monthly investigation limit returns 402 with an upgrade hint.
        String ws = wsOf(gina);
        for (int i = 0; i < com.pulseagent.billing.Plan.FREE.investigationsPerMonth; i++) usage.countInvestigation(ws);
        var res = mvc.perform(w(post("/api/investigations"), gina).contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"why?\"}"))
                .andExpect(status().isPaymentRequired()).andReturn().getResponse().getContentAsString();
        assertThat(res).contains("Upgrade");
    }

    @Test
    void builtInAiIsMeteredAndStopsAtThePlanAllowance() {
        String ws = "ws_meter_test";
        var fake = new com.pulseagent.llm.Llm.Provider() {
            public String name() { return "fake"; }
            public String model() { return "fake-1"; }
            public com.pulseagent.llm.Llm.Session session(String system, java.util.List<com.pulseagent.llm.Llm.ToolSpec> tools) {
                return new com.pulseagent.llm.Llm.Session() {
                    public void user(String t) {}
                    public void assistant(String t) {}
                    public void toolResults(java.util.List<com.pulseagent.llm.Llm.ToolResult> r) {}
                    public com.pulseagent.llm.Llm.Turn next(boolean allowTools) { return new com.pulseagent.llm.Llm.Turn("ok", java.util.List.of()); }
                    public long lastTokens() { return 100_000; }
                };
            }
        };
        var s = new com.pulseagent.billing.MeteredProvider(fake, ws, usage).session("sys", java.util.List.of());
        s.next(false);
        s.next(false);
        assertThat(usage.usage(ws).aiTokens()).isEqualTo(200_000);
        // Free allows 150k tokens a month: the next call is refused before reaching the model.
        org.junit.jupiter.api.Assertions.assertThrows(com.pulseagent.billing.AiQuotaException.class, () -> s.next(false));
    }

    @Test
    void upiUpgradeNeedsAdminApproval() throws Exception {
        Cookie hank = signup("hank@example.com", "Hank Corp");
        Cookie admin = signup("admin@example.com", "Platform");
        String up = "{\"plan\":\"%s\",\"utr\":\"%s\"}";
        mvc.perform(w(post("/api/billing/upgrade"), hank).contentType(MediaType.APPLICATION_JSON).content(up.formatted("pro", "12345")))
                .andExpect(status().isBadRequest());
        mvc.perform(w(post("/api/billing/upgrade"), hank).contentType(MediaType.APPLICATION_JSON).content(up.formatted("free", "123456789012")))
                .andExpect(status().isBadRequest());
        mvc.perform(w(post("/api/billing/upgrade"), hank).contentType(MediaType.APPLICATION_JSON).content(up.formatted("pro", "123456789012")))
                .andExpect(status().isAccepted());
        mvc.perform(w(post("/api/billing/upgrade"), hank).contentType(MediaType.APPLICATION_JSON).content(up.formatted("team", "123456789013")))
                .andExpect(status().isBadRequest()); // one pending request at a time
        // Only platform admins see or decide payments; others get 404.
        mvc.perform(get("/api/platform/upgrades").cookie(hank)).andExpect(status().isNotFound());
        mvc.perform(get("/api/platform/upgrades").header("X-API-Key", aliceAdminKey)).andExpect(status().isNotFound());
        JsonNode pending = M.readTree(mvc.perform(get("/api/platform/upgrades").cookie(admin)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String id = null;
        for (JsonNode p : pending) if ("hank@example.com".equals(p.path("requested_by").asText())) id = p.path("id").asText();
        assertThat(id).isNotNull();
        mvc.perform(w(post("/api/platform/upgrades/" + id + "/approve"), hank).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
        mvc.perform(w(post("/api/platform/upgrades/" + id + "/approve"), admin).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        JsonNode bill = M.readTree(mvc.perform(get("/api/billing").cookie(hank)).andReturn().getResponse().getContentAsString());
        assertThat(bill.path("plan").path("id").asText()).isEqualTo("pro");
        assertThat(bill.path("plan").path("expiresAt").asText()).isNotBlank();
        assertThat(bill.path("pending").isNull() || bill.path("pending").isMissingNode()).isTrue();
        assertThat(M.readTree(mvc.perform(get("/api/auth/me").cookie(admin)).andReturn().getResponse().getContentAsString())
                .path("platformAdmin").asBoolean()).isTrue();
        // The same UTR can't be reused.
        mvc.perform(w(post("/api/billing/upgrade"), hank).contentType(MediaType.APPLICATION_JSON).content(up.formatted("team", "123456789012")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void demoSessionIsReadOnlyAndConfinedToTheDemoWorkspace() throws Exception {
        Cookie demo = mvc.perform(post("/api/auth/demo")).andExpect(status().isOk())
                .andExpect(cookie().httpOnly("pa_session", true)).andReturn().getResponse().getCookie("pa_session");

        var me = M.readTree(mvc.perform(get("/api/auth/me").cookie(demo)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(me.path("demo").asBoolean()).isTrue();
        assertThat(me.path("workspaceId").asText()).isEqualTo("ws_demo");
        assertThat(me.path("platformAdmin").asBoolean()).isFalse();

        // It can read the seeded incident end to end.
        var inv = M.readTree(mvc.perform(get("/api/investigations/inv_de30c0ffee000001").cookie(demo)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(inv.path("report").path("confidence").asText()).isEqualTo("high");
        assertThat(inv.path("charts").get(0).path("points").size()).isGreaterThan(100);
        assertThat(mvc.perform(get("/api/errors").cookie(demo)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .contains("PoolExhaustedException");
        assertThat(mvc.perform(get("/api/actions").cookie(demo)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .contains("act_demo_rollback");

        // Every write is refused, even with the CSRF header and owner-level reads.
        mvc.perform(w(post("/api/investigations"), demo).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"why?\",\"service\":\"payment-service\"}")).andExpect(status().isForbidden());
        mvc.perform(w(post("/api/actions/act_demo_rollback/approve"), demo).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(w(post("/api/admin/keys"), demo).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"x\",\"scope\":\"admin\"}")).andExpect(status().isForbidden());
        mvc.perform(w(put("/api/admin/settings"), demo).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(w(delete("/api/schedules/sch_demo_checkout"), demo)).andExpect(status().isForbidden());
        mvc.perform(w(post("/api/auth/switch"), demo).contentType(MediaType.APPLICATION_JSON)
                .content("{\"workspaceId\":\"" + wsOf(alice) + "\"}")).andExpect(status().isForbidden());
        assertThat(mvc.perform(get("/api/actions").cookie(demo)).andReturn().getResponse().getContentAsString()).contains("PENDING");

        // No platform admin access, and other workspaces stay invisible.
        mvc.perform(get("/api/platform/workspaces").cookie(demo)).andExpect(status().isNotFound());
        assertThat(mvc.perform(get("/api/investigations").cookie(alice)).andReturn().getResponse().getContentAsString())
                .doesNotContain("inv_de30c0ffee000001");

        mvc.perform(w(post("/api/auth/logout"), demo)).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").cookie(demo)).andExpect(status().isUnauthorized());
    }

    static String slackSig(String secret, long ts, String body) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        return "v0=" + java.util.HexFormat.of().formatHex(mac.doFinal(("v0:" + ts + ":" + body).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Test
    void slackSlashCommandNeedsTheWorkspaceSigningSecret() throws Exception {
        String secret = "0123456789abcdef0123456789abcdef";
        mvc.perform(w(put("/api/admin/settings"), alice).contentType(MediaType.APPLICATION_JSON)
                .content("{\"values\":{\"slack.signingSecret\":\"" + secret + "\"}}")).andExpect(status().isOk());
        mvc.perform(w(put("/api/admin/settings"), alice).contentType(MediaType.APPLICATION_JSON)
                .content("{\"values\":{\"slack.signingSecret\":\"not-a-secret\"}}")).andExpect(status().isBadRequest());
        assertThat(mvc.perform(get("/api/admin/settings").cookie(alice)).andReturn().getResponse().getContentAsString()).doesNotContain(secret);

        String ws = wsOf(alice);
        String body = "team_id=T1&user_name=alice&text=payment-service%3A+why+are+slack+payments+failing%3F"
                + "&response_url=https%3A%2F%2Fhooks.slack.com%2Fcommands%2FT1%2F1%2Fabc";
        long now = java.time.Instant.now().getEpochSecond();

        // Correctly signed: starts an investigation and answers in the channel.
        String ok = mvc.perform(post("/api/v1/slack/" + ws + "/command").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header("X-Slack-Request-Timestamp", String.valueOf(now)).header("X-Slack-Signature", slackSig(secret, now, body)).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(ok).contains("in_channel").contains("Investigating");
        assertThat(mvc.perform(get("/api/investigations").cookie(alice)).andReturn().getResponse().getContentAsString())
                .contains("why are slack payments failing?").contains("slack");

        // Forged, replayed, or another workspace's secret: rejected and nothing starts.
        mvc.perform(post("/api/v1/slack/" + ws + "/command").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .header("X-Slack-Request-Timestamp", String.valueOf(now)).header("X-Slack-Signature", slackSig("ffffffffffffffffffffffffffffffff", now, body)).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/slack/" + ws + "/command").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .header("X-Slack-Request-Timestamp", String.valueOf(now - 600)).header("X-Slack-Signature", slackSig(secret, now - 600, body)).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/slack/" + ws + "/command").contentType(MediaType.APPLICATION_FORM_URLENCODED).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/slack/" + wsOf(bob) + "/command").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .header("X-Slack-Request-Timestamp", String.valueOf(now)).header("X-Slack-Signature", slackSig(secret, now, body)).content(body))
                .andExpect(status().isUnauthorized());
        assertThat(mvc.perform(get("/api/investigations").cookie(bob)).andReturn().getResponse().getContentAsString())
                .doesNotContain("slack payments");

        String help = "text=help&user_name=alice";
        assertThat(mvc.perform(post("/api/v1/slack/" + ws + "/command").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header("X-Slack-Request-Timestamp", String.valueOf(now)).header("X-Slack-Signature", slackSig(secret, now, help)).content(help))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).contains("ephemeral").contains("/pulse status");
    }

    @Test
    void errorsFromAnyLanguageAreAcceptedGroupedAndLabelled() throws Exception {
        String python = "{\"service\":\"shop-api\",\"language\":\"python\",\"environment\":\"production\",\"exceptionClass\":\"django.db.utils.OperationalError\","
                + "\"message\":\"connection to server timed out\",\"httpMethod\":\"POST\",\"path\":\"/api/orders\","
                + "\"frames\":[{\"methodName\":\"execute\",\"fileName\":\"/usr/local/lib/python3.12/site-packages/django/db/backends/utils.py\",\"lineNumber\":80},"
                + "{\"methodName\":\"create_order\",\"fileName\":\"app/services/orders.py\",\"lineNumber\":42}],"
                + "\"causes\":[{\"exceptionClass\":\"psycopg2.OperationalError\",\"message\":\"timeout\"}]}";
        var res = mvc.perform(post("/api/v1/errors").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(python))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String id = M.readTree(res).path("errorId").asText();
        assertThat(id).startsWith("err_");

        String node = "{\"service\":\"web\",\"language\":\"node\",\"exceptionClass\":\"TypeError\",\"message\":\"Cannot read properties of undefined\","
                + "\"frames\":[{\"className\":\"Object.<anonymous>\",\"methodName\":\"<anonymous>\",\"fileName\":\"C:\\\\app\\\\src\\\\cart.ts\",\"lineNumber\":9}]}";
        mvc.perform(post("/api/v1/errors").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(node)).andExpect(status().isAccepted());
        String go = "{\"service\":\"pay\",\"language\":\"go\",\"exceptionClass\":\"*errors.errorString\",\"message\":\"boom\","
                + "\"frames\":[{\"methodName\":\"(*Service).Charge\",\"fileName\":\"internal/pay/service.go\",\"lineNumber\":55}]}";
        mvc.perform(post("/api/v1/errors").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(go)).andExpect(status().isAccepted());

        // The same Python error again is one group with a higher count, and the old Java payload shape still works.
        mvc.perform(post("/api/v1/errors").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(python)).andExpect(status().isAccepted());
        mvc.perform(post("/api/v1/errors").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON)
                .content("{\"service\":\"legacy\",\"exceptionClass\":\"com.acme.PayException\",\"frames\":[{\"className\":\"com.acme.Pay\",\"methodName\":\"charge\",\"fileName\":\"Pay.java\",\"lineNumber\":18}]}"))
                .andExpect(status().isAccepted());

        var list = M.readTree(mvc.perform(get("/api/errors").cookie(alice)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        com.fasterxml.jackson.databind.JsonNode py = null, legacy = null;
        for (var g : list) { if (id.equals(g.path("id").asText())) py = g; if ("legacy".equals(g.path("service").asText())) legacy = g; }
        assertThat(py).isNotNull();
        assertThat(py.path("language").asText()).isEqualTo("python");
        assertThat(py.path("count").asLong()).isEqualTo(2);
        assertThat(py.path("topFrame").asText()).isEqualTo("create_order(app/services/orders.py:42)");   // site-packages is not "your code"
        assertThat(legacy.path("topFrame").asText()).isEqualTo("com.acme.Pay.charge(Pay.java:18)");

        // Bad input is still refused, in every language.
        for (String bad : new String[]{
                "{\"service\":\"x\",\"exceptionClass\":\"bad class name\",\"frames\":[]}",
                "{\"service\":\"x\",\"exceptionClass\":\"E\",\"language\":\"Py thon\",\"frames\":[]}",
                "{\"service\":\"x\",\"exceptionClass\":\"E\",\"frames\":[{\"fileName\":\"a\\u0000b.py\",\"lineNumber\":1}]}",
                "{\"service\":\"x\",\"exceptionClass\":\"E\",\"frames\":[{\"fileName\":\"<script>.js\",\"lineNumber\":1}]}"}) {
            mvc.perform(post("/api/v1/errors").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(bad)).andExpect(status().isBadRequest());
        }
        // Another workspace never sees them.
        assertThat(mvc.perform(get("/api/errors").cookie(bob)).andReturn().getResponse().getContentAsString()).doesNotContain("shop-api");
    }

    @Test
    void sdkFilesAreDownloadableAsPlainTextAndNothingElseIsServedThere() throws Exception {
        for (String f : new String[]{"linecause.py", "linecause.js", "linecause.d.ts"}) {
            var r = mvc.perform(get("/sdk/" + f)).andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", containsString("text/plain"))).andReturn().getResponse();
            assertThat(r.getContentAsString()).containsIgnoringCase("linecause").doesNotContain("PULSEAGENT_SECRET");
        }
        mvc.perform(get("/sdk/application.yml")).andExpect(status().isNotFound());
        mvc.perform(get("/sdk/..%2Fapplication.yml")).andExpect(status().is4xxClientError());
        mvc.perform(get("/sdk/linecause.py/../../application.yml")).andExpect(status().is4xxClientError());
    }

    @Test
    void writeupsAndIncidentCostWorkPerWorkspaceAndStayReadOnlyInTheDemo() throws Exception {
        // A real failing service, so the investigation has errors to count.
        String ev = "{\"service\":\"wr-svc\",\"language\":\"python\",\"exceptionClass\":\"ValueError\",\"message\":\"bad\",\"frames\":[{\"methodName\":\"f\",\"fileName\":\"app/x.py\",\"lineNumber\":3}]}";
        String errId = null;
        for (int i = 0; i < 3; i++) {
            errId = M.readTree(mvc.perform(post("/api/v1/errors").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(ev))
                    .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("errorId").asText();
            Thread.sleep(1100);   // the SDK de-duplicates within a second; the server counts each report
        }
        String id = M.readTree(mvc.perform(w(post("/api/investigations"), alice).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"Why is wr-svc failing?\",\"service\":\"wr-svc\",\"errorGroupId\":\"" + errId + "\"}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("id").asText();
        for (int i = 0; i < 60; i++) {
            String st = M.readTree(mvc.perform(get("/api/investigations/" + id).cookie(alice)).andReturn().getResponse().getContentAsString()).path("status").asText();
            if (st.equals("COMPLETED") || st.equals("FAILED")) break;
            Thread.sleep(500);
        }

        // Cost in rupees needs the workspace's average order value.
        var before = M.readTree(mvc.perform(get("/api/investigations/" + id + "/impact").cookie(alice)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(before.path("failedRequests").asLong()).isEqualTo(3);
        assertThat(before.path("needsSetting").asBoolean()).isTrue();
        assertThat(before.path("valueAtRiskInr").isNull()).isTrue();
        mvc.perform(w(put("/api/admin/settings"), alice).contentType(MediaType.APPLICATION_JSON).content("{\"values\":{\"business.avgOrderValueInr\":\"abc\"}}")).andExpect(status().isBadRequest());
        mvc.perform(w(put("/api/admin/settings"), alice).contentType(MediaType.APPLICATION_JSON).content("{\"values\":{\"business.avgOrderValueInr\":\"1450\"}}")).andExpect(status().isOk());
        var after = M.readTree(mvc.perform(get("/api/investigations/" + id + "/impact").cookie(alice)).andReturn().getResponse().getContentAsString());
        assertThat(after.path("valueAtRiskInr").asLong()).isEqualTo(3 * 1450L);
        assertThat(after.path("needsSetting").asBoolean()).isFalse();

        // Write-ups: no AI is configured in tests, so summaries come from templates and say so.
        var mgr = M.readTree(mvc.perform(w(post("/api/investigations/" + id + "/writeups"), alice).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"manager\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(mgr.path("source").asText()).isEqualTo("offline");
        assertThat(mgr.path("text").asText()).contains("3 requests failed").contains("₹4,350");
        var hindi = M.readTree(mvc.perform(w(post("/api/investigations/" + id + "/writeups"), alice).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"ceo\",\"lang\":\"hi\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(hindi.path("lang").asText()).isEqualTo("en");
        assertThat(hindi.path("note").asText()).contains("need AI");
        assertThat(M.readTree(mvc.perform(w(post("/api/investigations/" + id + "/writeups"), alice).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"postmortem\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("text").asText()).startsWith("# Postmortem");
        mvc.perform(w(post("/api/investigations/" + id + "/writeups"), alice).contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"repro\"}")).andExpect(status().isBadRequest());
        mvc.perform(w(post("/api/investigations/" + id + "/writeups"), alice).contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"poem\"}")).andExpect(status().isBadRequest());

        // They are stored with the investigation and come back with it.
        var saved = M.readTree(mvc.perform(get("/api/investigations/" + id).cookie(alice)).andReturn().getResponse().getContentAsString());
        assertThat(saved.path("writeups").has("manager:en")).isTrue();
        assertThat(saved.path("writeups").has("postmortem:en")).isTrue();

        // Another workspace can neither read the cost nor write about it.
        mvc.perform(get("/api/investigations/" + id + "/impact").cookie(bob)).andExpect(status().isNotFound());
        mvc.perform(w(post("/api/investigations/" + id + "/writeups"), bob).contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"ceo\"}")).andExpect(status().isNotFound());

        // The public demo shows the saved write-ups but can generate nothing.
        Cookie demo = mvc.perform(post("/api/auth/demo")).andReturn().getResponse().getCookie("pa_session");
        var demoInv = M.readTree(mvc.perform(get("/api/investigations/inv_de30c0ffee000001").cookie(demo)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(demoInv.path("writeups").has("postmortem:en")).isTrue();
        assertThat(demoInv.path("writeups").has("repro:en")).isTrue();
        mvc.perform(get("/api/investigations/inv_de30c0ffee000001/impact").cookie(demo)).andExpect(status().isOk());
        mvc.perform(w(post("/api/investigations/inv_de30c0ffee000001/writeups"), demo).contentType(MediaType.APPLICATION_JSON).content("{\"kind\":\"ceo\"}")).andExpect(status().isForbidden());
    }

    @Test
    void deploysAreReportedByCiAndStayPrivateToTheWorkspace() throws Exception {
        String body = "{\"service\":\"checkout\",\"commitSha\":\"489BB41\",\"version\":\"v1.4.2\",\"environment\":\"production\"}";
        var first = M.readTree(mvc.perform(post("/api/v1/deploys").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        assertThat(first.path("status").asText()).isEqualTo("WATCHING");
        assertThat(first.path("commitSha").asText()).isEqualTo("489bb41");
        assertThat(first.path("id").asText()).startsWith("dpl_");
        // CI retries must not create a second deploy.
        var again = M.readTree(mvc.perform(post("/api/v1/deploys").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        assertThat(again.path("id").asText()).isEqualTo(first.path("id").asText());

        for (String bad : new String[]{
                "{\"service\":\"bad service!\"}", "{\"service\":\"x\",\"commitSha\":\"not-a-sha\"}",
                "{\"service\":\"x\",\"deployedAt\":\"yesterday\"}",
                "{\"service\":\"x\",\"deployedAt\":\"" + java.time.Instant.now().minusSeconds(2 * 86_400) + "\"}",
                "{\"service\":\"x\",\"deployedAt\":\"" + java.time.Instant.now().plusSeconds(3600) + "\"}"}) {
            mvc.perform(post("/api/v1/deploys").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(bad)).andExpect(status().isBadRequest());
        }
        // An ingest key can report deploys but not read anything.
        mvc.perform(get("/api/deploys").header("X-API-Key", aliceIngestKey)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/deploys").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());

        var list = M.readTree(mvc.perform(get("/api/deploys").cookie(alice)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(list).hasSize(1);
        assertThat(list.get(0).path("service").asText()).isEqualTo("checkout");
        assertThat(mvc.perform(get("/api/deploys").cookie(bob)).andReturn().getResponse().getContentAsString()).isEqualTo("[]");

        // The public demo shows its seeded deploys but cannot report any.
        Cookie demo = mvc.perform(post("/api/auth/demo")).andReturn().getResponse().getCookie("pa_session");
        var demoList = M.readTree(mvc.perform(get("/api/deploys").cookie(demo)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(demoList.toString()).contains("WORSE").contains("HEALTHY");
        mvc.perform(w(post("/api/deploys"), demo).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
    }

    @Test
    void fixPullRequestsAreOwnerOnlyPreviewContactsNothingAndTheDemoShowsAWorkingOne() throws Exception {
        // Alice's offline investigation has no code change to propose.
        String id = M.readTree(mvc.perform(w(post("/api/investigations"), alice).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"Why is fp-svc slow?\",\"service\":\"fp-svc\"}")).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).path("id").asText();
        for (int i = 0; i < 60; i++) {
            String st = M.readTree(mvc.perform(get("/api/investigations/" + id).cookie(alice)).andReturn().getResponse().getContentAsString()).path("status").asText();
            if (st.equals("COMPLETED") || st.equals("FAILED")) break;
            Thread.sleep(500);
        }
        var none = M.readTree(mvc.perform(get("/api/investigations/" + id + "/fix-pr").cookie(alice)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(none.path("available").asBoolean()).isFalse();
        assertThat(none.path("reason").asText()).contains("no suggested code change");
        assertThat(none.path("configured").asBoolean()).isFalse();
        mvc.perform(w(post("/api/investigations/" + id + "/fix-pr"), alice)).andExpect(status().isBadRequest());
        // An ingest key can never open one, and another workspace cannot even see the investigation.
        mvc.perform(post("/api/investigations/" + id + "/fix-pr").header("X-API-Key", aliceIngestKey)).andExpect(status().isForbidden());
        mvc.perform(get("/api/investigations/" + id + "/fix-pr").cookie(bob)).andExpect(status().isNotFound());
        mvc.perform(w(post("/api/investigations/" + id + "/fix-pr"), bob)).andExpect(status().isNotFound());

        // The demo shows a real, applicable fix (preview only) and can open nothing.
        Cookie demo = mvc.perform(post("/api/auth/demo")).andReturn().getResponse().getCookie("pa_session");
        var p = M.readTree(mvc.perform(get("/api/investigations/inv_de30c0ffee000001/fix-pr").cookie(demo)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(p.path("available").asBoolean()).isTrue();
        assertThat(p.path("title").asText()).startsWith("Fix: Connection pool exhausted");
        assertThat(p.path("files").get(0).path("path").asText()).endsWith("PaymentService.java");
        assertThat(p.path("body").asText()).contains("## Root cause").contains("Linecause never merges").contains("PaymentPoolRegressionTest");
        assertThat(p.path("configured").asBoolean()).isFalse();
        mvc.perform(w(post("/api/investigations/inv_de30c0ffee000001/fix-pr"), demo)).andExpect(status().isForbidden());
    }

    @Test
    void anonymousIsRejectedAndHealthIsOpen() throws Exception {
        mvc.perform(get("/api/investigations")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/investigations").header("X-API-Key", "pa_admin_not_a_real_key_000000000000")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/health")).andExpect(status().isOk());
    }

    @Test
    void passwordsAreCheckedAndWeakOnesRejected() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"alice@example.com\",\"password\":\"wrong password!!\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"c@example.com\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"alice@example.com\",\"password\":\"correct horse battery staple\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void workspacesAreIsolated() throws Exception {
        String event = """
                {"service":"payment-service","exceptionClass":"java.lang.IllegalStateException","message":"secret alice error",
                 "frames":[{"className":"com.demo.payment.PaymentService","methodName":"charge","fileName":"PaymentService.java","lineNumber":18}]}""";
        String firstIngest = mvc.perform(post("/api/v1/errors").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(event))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        // A new error group starts an investigation automatically; repeats of the same group within 30 minutes don't.
        String autoId = M.readTree(firstIngest).path("investigationId").asText();
        assertThat(autoId).startsWith("inv_");
        String secondIngest = mvc.perform(post("/api/v1/errors").header("X-API-Key", aliceIngestKey).contentType(MediaType.APPLICATION_JSON).content(event))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        assertThat(M.readTree(secondIngest).has("investigationId")).isFalse();
        mvc.perform(get("/api/investigations/" + autoId).cookie(alice)).andExpect(status().isOk());
        mvc.perform(get("/api/investigations/" + autoId).cookie(bob)).andExpect(status().isNotFound());
        String aliceErrors = mvc.perform(get("/api/errors").cookie(alice)).andReturn().getResponse().getContentAsString();
        String bobErrors = mvc.perform(get("/api/errors").cookie(bob)).andReturn().getResponse().getContentAsString();
        assertThat(aliceErrors).contains("secret alice error");
        assertThat(bobErrors).doesNotContain("secret alice error");

        var created = mvc.perform(post("/api/v1/investigations").header("X-API-Key", aliceAdminKey).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"why?\"}")).andExpect(status().isAccepted()).andReturn();
        String id = M.readTree(created.getResponse().getContentAsString()).path("id").asText();
        mvc.perform(get("/api/investigations/" + id).cookie(alice)).andExpect(status().isOk());
        mvc.perform(get("/api/investigations/" + id).cookie(bob)).andExpect(status().isNotFound());

        // Bob can't switch into Alice's workspace.
        JsonNode me = M.readTree(mvc.perform(get("/api/auth/me").cookie(alice)).andReturn().getResponse().getContentAsString());
        mvc.perform(w(post("/api/auth/switch"), bob).contentType(MediaType.APPLICATION_JSON)
                .content("{\"workspaceId\":\"" + me.path("workspaceId").asText() + "\"}")).andExpect(status().isForbidden());
    }

    @Test
    void ingestKeyIsLeastPrivilege() throws Exception {
        mvc.perform(get("/api/investigations").header("X-API-Key", aliceIngestKey)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/settings").header("X-API-Key", aliceIngestKey)).andExpect(status().isForbidden());
    }

    @Test
    void membersCannotAdminister() throws Exception {
        var invite = M.readTree(mvc.perform(w(post("/api/admin/invites"), alice).contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"MEMBER\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("link").asText();
        String token = invite.substring(invite.lastIndexOf('/') + 1);
        var res = mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"carol@example.com\",\"password\":\"correct horse battery staple\",\"inviteToken\":\"" + token + "\"}"))
                .andExpect(status().isOk()).andReturn();
        Cookie carol = res.getResponse().getCookie("pa_session");
        mvc.perform(get("/api/investigations").cookie(carol)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/settings").cookie(carol)).andExpect(status().isForbidden());
        mvc.perform(w(post("/api/admin/keys"), carol).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\",\"scope\":\"admin\"}"))
                .andExpect(status().isForbidden());
        // Invite links work once.
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"dave@example.com\",\"password\":\"correct horse battery staple\",\"inviteToken\":\"" + token + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void secretsAreNeverReturnedAndSsrfIsBlocked() throws Exception {
        mvc.perform(w(put("/api/admin/settings"), alice).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"values\":{\"github.token\":\"ghp_topsecretvalue1234567890\",\"github.repo\":\"acme/app\"}}"))
                .andExpect(status().isOk());
        String settings = mvc.perform(get("/api/admin/settings").cookie(alice)).andReturn().getResponse().getContentAsString();
        assertThat(settings).doesNotContain("topsecret").contains("\"set\":true");
        for (String url : new String[]{"http://169.254.169.254/latest/meta-data", "https://127.0.0.1:9090", "https://10.1.2.3"}) {
            mvc.perform(w(put("/api/admin/settings"), alice).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"values\":{\"prometheus.url\":\"" + url + "\"}}")).andExpect(status().isBadRequest());
        }
    }

    @Test
    void cookieWritesNeedTheCsrfHeader() throws Exception {
        mvc.perform(post("/api/investigations").cookie(alice).contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void widgetKeysOnlyWorkFromAllowedOriginsAndOnlyOnWidgetRoutes() throws Exception {
        String key = createKey(alice, "{\"name\":\"intranet\",\"scope\":\"widget\",\"allowedOrigins\":[\"https://intranet.example.com\"]}");
        mvc.perform(post("/api/widget/investigations").header("X-Widget-Key", key).header("Origin", "https://evil.example.com")
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"hi\"}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/widget/investigations").header("X-Widget-Key", key).header("Origin", "https://intranet.example.com")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"Is checkout slow?\"}"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://intranet.example.com"));
        mvc.perform(get("/api/investigations").header("X-Widget-Key", key).header("Origin", "https://intranet.example.com"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/investigations").header("X-API-Key", key)).andExpect(status().isUnauthorized());
        mvc.perform(options("/api/widget/investigations").header("Origin", "https://intranet.example.com")
                .header("Access-Control-Request-Method", "POST")).andExpect(status().isNoContent());
    }

    @Test
    void revokedKeysStopWorking() throws Exception {
        String key = createKey(alice, "{\"name\":\"temp\",\"scope\":\"admin\"}");
        mvc.perform(get("/api/investigations").header("X-API-Key", key)).andExpect(status().isOk());
        JsonNode keys = M.readTree(mvc.perform(get("/api/admin/keys").cookie(alice)).andReturn().getResponse().getContentAsString());
        String id = null;
        for (JsonNode k : keys) if ("temp".equals(k.path("name").asText())) id = k.path("id").asText();
        mvc.perform(w(delete("/api/admin/keys/" + id), alice)).andExpect(status().isNoContent());
        mvc.perform(get("/api/investigations").header("X-API-Key", key)).andExpect(status().isUnauthorized());
    }

    @Autowired com.pulseagent.actions.ActionService actionService;

    @Test
    void onlyOwnersApproveActionsAndOnlyOnce() throws Exception {
        String ws = M.readTree(mvc.perform(get("/api/auth/me").cookie(alice)).andReturn().getResponse().getContentAsString()).path("workspaceId").asText();
        String id = actionService.propose(ws, null, "webhook", "Roll back abc1234", M.createObjectNode().put("kind", "rollback"), "test");
        // Bob (another workspace) can't see or touch it.
        assertThat(mvc.perform(get("/api/actions").cookie(bob)).andReturn().getResponse().getContentAsString()).doesNotContain(id);
        mvc.perform(w(post("/api/actions/" + id + "/approve"), bob)).andExpect(status().isBadRequest());
        // Ingest keys can't approve.
        mvc.perform(post("/api/actions/" + id + "/approve").header("X-API-Key", aliceIngestKey)).andExpect(status().isForbidden());
        // Owner approves: no webhook is configured, so execution fails safely and is recorded.
        mvc.perform(w(post("/api/actions/" + id + "/approve"), alice)).andExpect(status().isOk());
        assertThat(mvc.perform(get("/api/actions").cookie(alice)).andReturn().getResponse().getContentAsString()).contains("FAILED");
        // A decided action can't be approved again.
        mvc.perform(w(post("/api/actions/" + id + "/approve"), alice)).andExpect(status().isBadRequest());
    }

    @Test
    void securityHeadersArePresent() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                .andExpect(header().string("Cross-Origin-Resource-Policy", "same-origin"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
    }
}

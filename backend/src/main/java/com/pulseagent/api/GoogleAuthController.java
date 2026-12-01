package com.pulseagent.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulseagent.config.AppProperties;
import com.pulseagent.config.JsonUtil;
import com.pulseagent.security.AuthFilter;
import com.pulseagent.security.SessionTokenService;
import com.pulseagent.tenant.AuditService;
import com.pulseagent.tenant.Crypto;
import com.pulseagent.tenant.UserService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * "Continue with Google": OpenID Connect authorization code flow with PKCE, state and nonce.
 * The flow state lives in a short-lived signed, HttpOnly cookie scoped to this path, so the server stays stateless.
 * The ID token comes straight from Google's token endpoint over TLS (OIDC Core 3.1.3.7), and its issuer, audience,
 * expiry, nonce and verified email are checked before anyone is signed in.
 */
@RestController
@RequestMapping("/api/auth/google")
public class GoogleAuthController {

    private static final Logger log = LoggerFactory.getLogger(GoogleAuthController.class);
    static final String FLOW_COOKIE = "pa_oauth";
    private static final String AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final Set<String> ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");
    private static final long FLOW_SECONDS = 600;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    private final String clientId;
    private final String clientSecret;
    private final SessionTokenService sessions;
    private final UserService users;
    private final AuditService audit;
    private final AppProperties props;
    private final String publicUrl;

    public GoogleAuthController(@Value("${app.google.client-id:}") String clientId, @Value("${app.google.client-secret:}") String clientSecret,
                                SessionTokenService sessions, UserService users, AuditService audit, AppProperties props) {
        this.clientId = clientId == null ? "" : clientId.trim();
        this.clientSecret = clientSecret == null ? "" : clientSecret.trim();
        this.sessions = sessions;
        this.users = users;
        this.audit = audit;
        this.props = props;
        this.publicUrl = props.platform().publicUrl().replaceAll("/+$", "");
    }

    public boolean enabled() {
        return !clientId.isEmpty() && !clientSecret.isEmpty();
    }

    private String redirectUri() {
        return publicUrl + "/api/auth/google/callback";
    }

    /** Starts the flow: remembers state/PKCE/nonce (and an optional invite) in a signed cookie, then redirects to Google. */
    @GetMapping("/start")
    public ResponseEntity<Void> start(@RequestParam(required = false) String invite) {
        if (!enabled()) return fail("unavailable");
        String state = Crypto.randomToken(24), verifier = Crypto.randomToken(48), nonce = Crypto.randomToken(24);
        Map<String, String> flow = new LinkedHashMap<>();
        flow.put("kind", "oauth");
        flow.put("state", state);
        flow.put("verifier", verifier);
        flow.put("nonce", nonce);
        flow.put("until", String.valueOf(Instant.now().getEpochSecond() + FLOW_SECONDS));
        if (invite != null && invite.matches("[A-Za-z0-9_-]{10,100}")) flow.put("invite", invite);
        String url = AUTH_URL + "?response_type=code"
                + "&client_id=" + enc(clientId)
                + "&redirect_uri=" + enc(redirectUri())
                + "&scope=" + enc("openid email profile")
                + "&state=" + enc(state)
                + "&nonce=" + enc(nonce)
                + "&code_challenge=" + enc(s256(verifier)) + "&code_challenge_method=S256"
                + "&prompt=select_account";
        return ResponseEntity.status(302).header(HttpHeaders.LOCATION, url)
                .header(HttpHeaders.SET_COOKIE, flowCookie(sessions.issue(flow), Duration.ofSeconds(FLOW_SECONDS)).toString())
                .build();
    }

    /** Google redirects back here with a one-time code; exchange it, verify the ID token and sign the user in. */
    @GetMapping("/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code, @RequestParam(required = false) String state,
                                         @RequestParam(required = false) String error, HttpServletRequest req) {
        if (!enabled()) return fail("unavailable");
        if (error != null) return fail("denied");
        Map<String, String> flow = readFlow(req);
        if (flow == null || code == null || state == null || !"oauth".equals(flow.get("kind"))
                || Instant.now().getEpochSecond() > parseLong(flow.get("until"))
                || !MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8), flow.get("state").getBytes(StandardCharsets.UTF_8))) {
            return fail("expired");
        }
        JsonNode claims;
        try {
            claims = exchange(code, flow.get("verifier"));
        } catch (Exception e) {
            log.warn("Google token exchange failed: {}", e.getClass().getSimpleName());
            return fail("unavailable");
        }
        if (claims == null
                || !ISSUERS.contains(claims.path("iss").asText())
                || !audienceMatches(claims.path("aud"))
                || claims.path("exp").asLong(0) <= Instant.now().getEpochSecond()
                || !flow.get("nonce").equals(claims.path("nonce").asText())) {
            return fail("invalid");
        }
        if (!claims.path("email_verified").asBoolean(false)) return fail("unverified");
        String email = claims.path("email").asText(null);
        String givenName = claims.path("given_name").asText("");
        try {
            String workspaceName = givenName.isBlank() ? null : JsonUtil.truncate(givenName.replaceAll("[\\p{Cntrl}<>]", ""), 60) + "'s workspace";
            String userId = users.loginWithGoogle(claims.path("sub").asText(null), email, workspaceName, flow.get("invite"));
            var ws = users.firstWorkspace(userId);
            if (ws.isEmpty()) return fail("noworkspace");
            String normalized = UserService.normalizeEmail(email);
            audit.log(ws.get(), normalized, "login", "google");
            String token = sessions.issue(Map.of("kind", "user", "sub", userId, "ws", ws.get(), "name", normalized));
            return ResponseEntity.status(302).header(HttpHeaders.LOCATION, publicUrl + "/#/app")
                    .header(HttpHeaders.SET_COOKIE, sessionCookie(token).toString())
                    .header(HttpHeaders.SET_COOKIE, flowCookie("", Duration.ZERO).toString())
                    .build();
        } catch (IllegalArgumentException e) {
            String m = e.getMessage() == null ? "" : e.getMessage();
            return fail(m.contains("invite") ? "invite" : m.equals("conflict") ? "conflict" : "invalid");
        }
    }

    private JsonNode exchange(String code, String verifier) throws Exception {
        String form = "grant_type=authorization_code&code=" + enc(code) + "&client_id=" + enc(clientId) + "&client_secret=" + enc(clientSecret)
                + "&redirect_uri=" + enc(redirectUri()) + "&code_verifier=" + enc(verifier);
        HttpRequest r = HttpRequest.newBuilder(URI.create(TOKEN_URL)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        HttpResponse<String> res = HTTP.send(r, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) {
            log.warn("Google token endpoint returned HTTP {}", res.statusCode());
            return null;
        }
        String idToken = JsonUtil.M.readTree(res.body()).path("id_token").asText(null);
        if (idToken == null) return null;
        String[] parts = idToken.split("\\.");
        if (parts.length != 3) return null;
        return JsonUtil.M.readTree(Base64.getUrlDecoder().decode(parts[1]));
    }

    private boolean audienceMatches(JsonNode aud) {
        if (aud.isTextual()) return clientId.equals(aud.asText());
        if (aud.isArray()) for (JsonNode a : aud) if (clientId.equals(a.asText())) return true;
        return false;
    }

    private Map<String, String> readFlow(HttpServletRequest req) {
        if (req.getCookies() == null) return null;
        for (Cookie c : req.getCookies()) if (FLOW_COOKIE.equals(c.getName())) return sessions.verify(c.getValue());
        return null;
    }

    /** Lax, not Strict: the browser must send it on the top-level redirect back from Google. Scoped to this path only. */
    private ResponseCookie flowCookie(String value, Duration maxAge) {
        return ResponseCookie.from(FLOW_COOKIE, value).httpOnly(true).secure(props.security().secureCookies())
                .sameSite("Lax").path("/api/auth/google").maxAge(maxAge).build();
    }

    private ResponseCookie sessionCookie(String token) {
        return ResponseCookie.from(AuthFilter.COOKIE, token).httpOnly(true).secure(props.security().secureCookies())
                .sameSite("Strict").path("/").maxAge(Duration.ofSeconds(sessions.ttlSeconds())).build();
    }

    private ResponseEntity<Void> fail(String reason) {
        return ResponseEntity.status(302).header(HttpHeaders.LOCATION, publicUrl + "/?auth_error=" + reason + "#/login")
                .header(HttpHeaders.SET_COOKIE, flowCookie("", Duration.ZERO).toString()).build();
    }

    private static String s256(String verifier) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(d);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return 0;
        }
    }
}

package com.pulseagent.slack;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pulseagent.config.AppProperties;
import com.pulseagent.config.JsonUtil;
import com.pulseagent.investigation.InvestigationService;
import com.pulseagent.notify.NotificationService;
import com.pulseagent.tenant.AuditService;
import com.pulseagent.tenant.SettingsService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The /pulse Slack slash command. Each workspace connects its own Slack app; requests are
 * authenticated only by that app's signing secret (HMAC-SHA256 over the raw body, 5-minute
 * replay window), so the URL alone grants nothing. Replies within Slack's 3 seconds, then
 * posts the finished investigation to the command's response_url.
 */
@RestController
public class SlackController {

    private static final Pattern WS = Pattern.compile("ws_[A-Za-z0-9_]{1,36}");
    private static final Pattern SERVICE_PREFIX = Pattern.compile("^([A-Za-z0-9._-]{1,100}):\\s+(.+)$", Pattern.DOTALL);
    private static final int MAX_BODY = 8_000;

    private final SettingsService settings;
    private final InvestigationService investigations;
    private final NotificationService notify;
    private final AuditService audit;
    private final String publicUrl;

    public SlackController(SettingsService settings, InvestigationService investigations, NotificationService notify,
                           AuditService audit, AppProperties props) {
        this.settings = settings;
        this.investigations = investigations;
        this.notify = notify;
        this.audit = audit;
        this.publicUrl = props.platform().publicUrl() == null ? "" : props.platform().publicUrl().replaceAll("/+$", "");
    }

    @PostMapping(value = "/api/v1/slack/{ws}/command", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<?> command(@PathVariable String ws,
                                     @RequestHeader(value = "X-Slack-Request-Timestamp", required = false) String timestamp,
                                     @RequestHeader(value = "X-Slack-Signature", required = false) String signature,
                                     @RequestBody(required = false) String body) {
        if (!WS.matcher(ws).matches() || body == null || body.length() > MAX_BODY) return ResponseEntity.notFound().build();
        String secret = settings.get(ws, "slack.signingSecret");
        if (secret == null || !verify(secret, timestamp, signature, body)) {
            return ResponseEntity.status(401).body(Map.of("error", "invalid signature"));
        }

        Map<String, String> f = parseForm(body);
        String text = f.getOrDefault("text", "").trim();
        String user = f.getOrDefault("user_name", "someone").replaceAll("[^A-Za-z0-9._-]", "");
        String responseUrl = f.getOrDefault("response_url", "");

        if (text.isEmpty() || text.equalsIgnoreCase("help")) return ResponseEntity.ok(ephemeral(help()));
        if (text.equalsIgnoreCase("status") || text.equalsIgnoreCase("list")) return ResponseEntity.ok(ephemeral(recent(ws)));

        String service = null;
        String question = text;
        Matcher m = SERVICE_PREFIX.matcher(text);
        if (m.matches()) { service = m.group(1); question = m.group(2).trim(); }
        if (question.length() > 1000) question = question.substring(0, 1000);

        try {
            var inv = investigations.start(ws, question, service, 30, null, "slack");
            if (responseUrl.startsWith("https://hooks.slack.com/")) notify.replyInSlackWhenDone(inv.id, responseUrl, user);
            audit.log(ws, "slack:" + user, "investigation.started", question);
            ObjectNode r = JsonUtil.obj();
            r.put("response_type", "in_channel");
            r.put("text", ":mag: Investigating _" + esc(question) + "_" + (service != null ? " in `" + esc(service) + "`" : "")
                    + " for @" + user + ". The root cause will be posted here in about a minute. <" + publicUrl + "/#/app/inv/" + inv.id + "|Watch it live>");
            return ResponseEntity.ok(r);
        } catch (IllegalStateException e) { // includes PlanLimitException
            return ResponseEntity.ok(ephemeral(":warning: " + esc(e.getMessage())));
        }
    }

    /** Slack's v0 signature: "v0=" + hex(HMAC-SHA256(secret, "v0:" + timestamp + ":" + body)). */
    static boolean verify(String secret, String timestamp, String signature, String body) {
        if (timestamp == null || signature == null || !timestamp.matches("\\d{1,12}") || !signature.startsWith("v0=")) return false;
        long ts = Long.parseLong(timestamp);
        if (Math.abs(Instant.now().getEpochSecond() - ts) > 300) return false;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] expected = ("v0=" + HexFormat.of().formatHex(mac.doFinal(("v0:" + timestamp + ":" + body).getBytes(StandardCharsets.UTF_8))))
                    .getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    static Map<String, String> parseForm(String body) {
        Map<String, String> out = new HashMap<>();
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
            String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            if (out.size() < 40) out.put(k, v);
        }
        return out;
    }

    private String recent(String ws) {
        List<Map<String, Object>> list = investigations.list(ws);
        if (list.isEmpty()) return "No investigations yet. Try `/pulse why is checkout slow?`";
        StringBuilder sb = new StringBuilder("*Recent investigations*\n");
        list.stream().limit(5).forEach(i -> sb.append("• <").append(publicUrl).append("/#/app/inv/").append(i.get("id")).append("|")
                .append(esc(String.valueOf(i.get("title") != null ? i.get("title") : i.get("question")))).append("> · ")
                .append(String.valueOf(i.get("status")).toLowerCase()).append(i.get("confidence") != null ? " · " + i.get("confidence") + " confidence" : "").append("\n"));
        return sb.toString();
    }

    private static String help() {
        return "*PulseAgent* finds the root cause of incidents.\n"
                + "• `/pulse why is checkout slow?` starts an investigation and posts the result here\n"
                + "• `/pulse payment-service: why are payments failing?` focuses on one service\n"
                + "• `/pulse status` lists recent investigations";
    }

    private static ObjectNode ephemeral(String text) {
        ObjectNode r = JsonUtil.obj();
        r.put("response_type", "ephemeral").put("text", text);
        return r;
    }

    /** Escapes Slack mrkdwn control characters so user text can't inject links or mentions. */
    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

}

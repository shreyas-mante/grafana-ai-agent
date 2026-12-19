package com.pulseagent.fixpr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pulseagent.config.JsonUtil;
import com.pulseagent.net.HttpClients;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * GitHub's REST API with a write token. The token is only ever sent in the Authorization header, the
 * base URL is fixed by configuration, and every path segment is validated before it is used in a URL.
 */
public class GitHubRest implements GitHubWrite {

    static final long MAX_FILE_BYTES = 300_000;

    private final RestClient rest;
    private final String base;

    public GitHubRest(String apiUrl, String repo, String token) {
        if (repo == null || !repo.matches("[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}")) throw new IllegalArgumentException("The GitHub repository must look like owner/name.");
        this.base = "/repos/" + repo;
        this.rest = HttpClients.build(apiUrl, null, token, 20).mutate()
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28").build();
    }

    @Override
    public RepoInfo repo() {
        JsonNode r = call(() -> rest.get().uri(base).retrieve().body(JsonNode.class), "read the repository");
        return new RepoInfo(r.path("default_branch").asText("main"), r.path("permissions").path("push").asBoolean(false));
    }

    @Override
    public String branchSha(String branch) {
        JsonNode r = call(() -> rest.get().uri(base + "/git/ref/heads/" + enc(branch)).retrieve().body(JsonNode.class), "read branch " + branch);
        return r.path("object").path("sha").asText();
    }

    @Override
    public FileContent file(String path, String ref) {
        try {
            JsonNode r = rest.get().uri(base + "/contents/" + enc(path) + "?ref=" + UriUtils.encodeQueryParam(ref, StandardCharsets.UTF_8)).retrieve().body(JsonNode.class);
            if (r == null || !"file".equals(r.path("type").asText("file")) || !r.hasNonNull("content")) return null;
            if (r.path("size").asLong(0) > MAX_FILE_BYTES) throw new IllegalArgumentException(path + " is too large to change automatically.");
            String text = new String(Base64.getMimeDecoder().decode(r.path("content").asText()), StandardCharsets.UTF_8);
            return new FileContent(text, r.path("sha").asText());
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) return null;
            throw translate(e, "read " + path);
        }
    }

    @Override
    public boolean createBranch(String name, String sha) {
        ObjectNode body = JsonUtil.obj().put("ref", "refs/heads/" + name).put("sha", sha);
        try {
            rest.post().uri(base + "/git/refs").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity();
            return true;
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 422) return false;   // "Reference already exists"
            throw translate(e, "create the branch");
        }
    }

    @Override
    public void putFile(String path, String branch, String message, String content, String blobSha) {
        ObjectNode body = JsonUtil.obj().put("message", message).put("branch", branch)
                .put("content", Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8))).put("sha", blobSha);
        call(() -> rest.put().uri(base + "/contents/" + enc(path)).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity(), "commit " + path);
    }

    @Override
    public Pull createPull(String title, String body, String head, String baseBranch) {
        ObjectNode b = JsonUtil.obj().put("title", title).put("body", body).put("head", head).put("base", baseBranch);
        JsonNode r = call(() -> rest.post().uri(base + "/pulls").contentType(MediaType.APPLICATION_JSON).body(b).retrieve().body(JsonNode.class), "open the pull request");
        return new Pull(r.path("html_url").asText(), r.path("number").asInt());
    }

    @Override
    public void deleteBranch(String name) {
        try {
            rest.delete().uri(base + "/git/refs/heads/" + enc(name)).retrieve().toBodilessEntity();
        } catch (Exception ignored) {
            // best effort cleanup
        }
    }

    /** Encodes each path segment but keeps the slashes between them. */
    private static String enc(String path) {
        return UriUtils.encodePath(path, StandardCharsets.UTF_8);
    }

    private static <T> T call(java.util.function.Supplier<T> c, String what) {
        try {
            T r = c.get();
            if (r == null) throw new IllegalArgumentException("GitHub returned nothing when trying to " + what + ".");
            return r;
        } catch (RestClientResponseException e) {
            throw translate(e, what);
        }
    }

    static IllegalArgumentException translate(RestClientResponseException e, String what) {
        int s = e.getStatusCode().value();
        String reason = switch (s) {
            case 401 -> "GitHub did not accept the token.";
            case 403 -> "GitHub refused: the token needs Contents and Pull requests write access to this repository.";
            case 404 -> "GitHub could not find it, or the token has no access to this repository.";
            case 409 -> "GitHub reports a conflict.";
            case 422 -> "GitHub rejected the request (a pull request may already exist for this change).";
            default -> "GitHub answered HTTP " + s + ".";
        };
        return new IllegalArgumentException("Could not " + what + ". " + reason);
    }
}

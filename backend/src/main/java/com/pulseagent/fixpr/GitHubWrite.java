package com.pulseagent.fixpr;

/** The few GitHub operations a fix pull request needs. An interface so the logic is testable without GitHub. */
public interface GitHubWrite {

    record RepoInfo(String defaultBranch, boolean canPush) {}

    record FileContent(String content, String sha) {}

    record Pull(String url, int number) {}

    RepoInfo repo();

    String branchSha(String branch);

    /** The file on a branch, or null when it does not exist. */
    FileContent file(String path, String ref);

    /** Returns false when the branch already exists. */
    boolean createBranch(String name, String sha);

    void putFile(String path, String branch, String message, String content, String blobSha);

    Pull createPull(String title, String body, String head, String base);

    void deleteBranch(String name);
}

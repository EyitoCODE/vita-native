package dev.vitanative.library;

import org.json.JSONArray;
import org.json.JSONObject;

/** Runs on Android with app_process so release parsing uses Android's JSON implementation. */
public final class UpdateReleaseTest {
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    public static void main(String[] args) throws Exception {
        JSONArray feed = new JSONArray()
                .put(release("0.1.1", false, DIGEST, "github.com"))
                .put(release("0.10.0", false, DIGEST, "github.com"))
                .put(release("0.10.0-rc.11", false, DIGEST, "github.com"))
                .put(release("1.0.0", false, DIGEST, "github.com").put("prerelease", true))
                .put(release("9.0.0", true, DIGEST, "github.com"))
                .put(release("8.0.0", false, "", "github.com"))
                .put(release("7.0.0", false, DIGEST, "example.org"));
        UpdateRelease next = UpdateRelease.newest(feed.toString(), "0.1.0");
        require(next != null && next.version().equals("0.10.0"), "Choose the highest valid version");
        require(next.notes().equals("Test notes"), "Keep the release notes");
        require(next.sha256().equals("a".repeat(64)), "Keep the trusted digest");
        require(UpdateRelease.newest(feed.toString(), "0.10.0") == null, "Reject same or earlier versions");
        JSONArray prerelease = new JSONArray()
                .put(release("0.10.0-rc.11", false, DIGEST, "github.com"))
                .put(release("0.10.0-beta.1", false, DIGEST, "github.com").put("prerelease", true))
                .put(release("0.10.0-alpha.1", false, DIGEST, "github.com").put("prerelease", false));
        require(UpdateRelease.newest(prerelease.toString(), "0.9.0") == null,
                "Do not offer prerelease tags to stable users even if mislabeled");
        require(UpdateRelease.newest(prerelease.toString(), "0.10.0-rc.9") == null,
                "Do not offer another prerelease to RC users");
        prerelease.put(release("0.10.0", false, DIGEST, "github.com"));
        require(UpdateRelease.newest(prerelease.toString(), "0.10.0-rc.9").version().equals("0.10.0"),
                "Allow an installed RC to move to the stable release");
        JSONArray old = new JSONArray().put(release("0.12.0", false, DIGEST, "github.com"));
        require(UpdateRelease.newest(old.toString(), "0.2") == null, "Never offer build 19 to build 20");
        old.put(release("0.2", false, DIGEST, "github.com"));
        require(UpdateRelease.newest(old.toString(), "0.12.0").version().equals("0.2"), "Recognize build 20");
        old.put(release("0.13.0", false, DIGEST, "github.com"));
        require(UpdateRelease.newest(old.toString(), "0.2") != null, "Accept later releases");
        System.out.println("Update release selection tests passed.");
    }

    private static JSONObject release(String version, boolean draft, String digest, String host) throws Exception {
        String filename = "vita-native-" + version + ".apk";
        JSONObject asset = new JSONObject().put("name", filename).put("state", "uploaded")
                .put("browser_download_url", "https://" + host + "/EyitoCODE/vita-native/releases/download/v"
                        + version + "/" + filename)
                .put("digest", digest).put("size", 1234);
        return new JSONObject().put("tag_name", "v" + version).put("draft", draft)
                .put("body", "Test notes").put("assets", new JSONArray().put(asset));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

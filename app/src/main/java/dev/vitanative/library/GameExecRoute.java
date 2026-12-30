package dev.vitanative.library;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.UUID;

/** App-private route from a stock menu to its own separately built engine. */
public final class GameExecRoute {
    public static final String TITLE = "PCSE00293";
    static final String PROGRAM = "ffx_phyreApp.self";
    static final String LIBRARY = "libvitanative_pcse00293_engine.so";
    static final String ENGINE = ".ffx-engine-v1";
    static final String PREVIOUS_ENGINE = ".ffx-engine-previous";
    private static final String RECIPE_FILE = "ffx-recipe";
    private static final byte[] RECIPE = "ffx-us-standalone-thumb-812abd2a-811c1436-811cb2b2-v2\n"
            .getBytes(StandardCharsets.US_ASCII);
    public static final String EXTRA = "dev.vitanative.library.exec.v1";
    private static final long TTL_MS = 30_000;
    private static final String MENU_DIGEST = "ab8b8391be3695752fc6fb3916a32b827c0bd4efe127df29badce069698c576e";
    private static final String ENGINE_DIGEST = "eef7114e3a618d0b0f629dcc1a9c0d04db1728277357d4b7a6e9aaf00d202c29";

    private GameExecRoute() {}

    static boolean matchesInput(String title, Path menu, Path app0) throws IOException {
        if (!TITLE.equals(title)) return false;
        Path engine = app0.resolve(PROGRAM + ".elf");
        return Files.isRegularFile(engine, LinkOption.NOFOLLOW_LINKS)
                && matches(menu, MENU_DIGEST) && matches(engine, ENGINE_DIGEST);
    }

    private static boolean matches(Path file, String expected) throws IOException {
        byte[] bytes = fingerprint(file);
        for (int i = 0; i < bytes.length; ++i)
            if ((bytes[i] & 255) != Integer.parseInt(expected.substring(2*i, 2*i+2), 16)) return false;
        return true;
    }

    private static byte[] fingerprint(Path file) throws IOException {
        MessageDigest hash;
        try { hash = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException unavailable) { throw new IOException(unavailable); }
        try (InputStream stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = stream.read(buffer)) > 0;) hash.update(buffer, 0, n);
        }
        return hash.digest();
    }

    static void writeRecipe(Path pack) throws IOException {
        Files.write(pack.resolve(RECIPE_FILE), RECIPE, java.nio.file.StandardOpenOption.CREATE_NEW);
    }

    static void checkRecipe(Path pack) throws IOException {
        try (var in = Files.newInputStream(pack.resolve(RECIPE_FILE), LinkOption.NOFOLLOW_LINKS)) {
            if (MessageDigest.isEqual(StreamReads.read(in, RECIPE.length + 1), RECIPE)) return;
        }
        throw unavailable();
    }

    static void writeRuntime(Path pack, Path runtime) throws IOException {
        Files.write(pack.resolve("runtime-id"), fingerprint(runtime));
    }

    static void checkRuntime(Path pack, Path runtime) throws IOException {
        try (var input = Files.newInputStream(pack.resolve("runtime-id"), LinkOption.NOFOLLOW_LINKS)) {
            if (MessageDigest.isEqual(StreamReads.read(input, 33), fingerprint(runtime))) return;
        }
        throw unavailable();
    }

    static Path game(Context context) {
        return context.getFilesDir().toPath().resolve("games").resolve(TITLE);
    }

    static String readFirstStop(Context context) throws IOException {
        Path file = game(context).resolve("ffx-first-stop.log");
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw unavailable();
        try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            String line = new String(StreamReads.read(in, 160), StandardCharsets.US_ASCII);
            if (line.matches("PCSE00293 engine pid=[1-9][0-9]{0,9} (missing-call|unsupported-instruction)"
                    + " pc=0x[0-9a-f]{8} thumb_bit=[01] lr=0x[0-9a-f]{8}\\n")) return line.strip();
        }
        throw unavailable();
    }

    static String stockMarker(Path game) throws IOException {
        try (var in = Files.newInputStream(game.resolve("modules").resolve(BuildArchiveIdentity.MARKER),
                LinkOption.NOFOLLOW_LINKS)) {
            String value = new String(StreamReads.read(in, 120), StandardCharsets.US_ASCII);
            if (!value.matches("v2/PCSE00293/[A-Za-z0-9+/]{43}=\\n")) throw unavailable();
            return value.substring(0, value.length() - 1);
        }
    }

    private static PatchLaunchSpec spec(Context context, String build) throws IOException {
        Path game = game(context);
        if (!Files.isDirectory(game, LinkOption.NOFOLLOW_LINKS) ||
                !Files.isDirectory(game.resolve("modules"), LinkOption.NOFOLLOW_LINKS) ||
                !stockMarker(game).equals(build)) throw unavailable();
        Path engine = game.resolve(ENGINE);
        // A crash between the two publication renames must not strand a valid pack.
        if (Files.notExists(engine, LinkOption.NOFOLLOW_LINKS)) engine = game.resolve(PREVIOUS_ENGINE);
        if (!Files.isDirectory(engine, LinkOption.NOFOLLOW_LINKS)) throw unavailable();
        BuildArchiveIdentity.checkMarker(engine, build);
        checkRecipe(engine);
        // Path.of is API 34; the RP6 and other supported devices can run API 33.
        Path runtime = new java.io.File(context.getApplicationInfo().nativeLibraryDir, "libmain.so").toPath();
        checkRuntime(engine, runtime);
        return PatchLaunchSpec.readFinalFantasyEngine(engine, game);
    }

    public record Start(String[] arguments, Map<String,String> environment, String startupHex) {}

    /** Called by the running stock Activity, before it asks the renderer to stop. */
    public static Bundle create(Context context, Intent current, String title, String program,
                                int count, byte[] bytes) throws IOException {
        if (!TITLE.equals(title) || !PROGRAM.equals(program) ||
                !TITLE.equals(current.getStringExtra("experimental_title")) || current.hasExtra(EXTRA)) throw unavailable();
        GameExecArguments arguments = GameExecArguments.fromNative(count, bytes);
        String profile = current.getStringExtra("vita_profile");
        if (profile == null) profile = "default";
        if (!validProfile(profile)) throw unavailable();
        String build = stockMarker(game(context));
        spec(context, build);
        String token = UUID.randomUUID().toString();
        Path directory = tickets(context);
        Files.createDirectories(directory);
        long now = SystemClock.elapsedRealtime();
        // An unconsumed ticket is not a reusable launcher. Prune old private
        // entries on creation; normal success consumes the ticket on startup.
        try (var old = Files.newDirectoryStream(directory, "*.ticket")) {
            long oldestWall = System.currentTimeMillis() - 300_000;
            for (Path file : old) {
                BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (a.isRegularFile() && a.lastModifiedTime().toMillis() < oldestWall) Files.deleteIfExists(file);
            }
        }
        Files.createFile(directory.resolve(token + ".ticket"));
        var packet = new Bundle();
        packet.putString("token", token);
        packet.putString("profile", profile);
        packet.putString("build", build);
        packet.putLong("created", now);
        packet.putInt("count", arguments.count());
        packet.putByteArray("arguments", arguments.packed());
        return packet;
    }

    private static Path tickets(Context context) {
        return context.getCacheDir().toPath().resolve("game-exec-v1");
    }

    private static boolean validProfile(String profile) {
        return profile != null && profile.matches("default|[a-f0-9-]{36}");
    }

    private static Path ticket(Context context, Bundle packet) throws IOException {
        String token = packet.getString("token");
        long age = SystemClock.elapsedRealtime() - packet.getLong("created", -TTL_MS);
        if (token == null || !token.matches("[a-f0-9-]{36}") || age < 0 || age > TTL_MS ||
                !validProfile(packet.getString("profile"))) throw unavailable();
        return tickets(context).resolve(token + ".ticket");
    }

    static Intent afterExit(Context context, Intent old, Bundle packet) throws IOException {
        Path file = ticket(context, packet);
        String profile = packet.getString("profile");
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ||
                !new UserProfiles(context).active().id().equals(profile)) throw unavailable();
        spec(context, packet.getString("build"));
        // Keep the gameplay options provided to the private stock Activity;
        // deliberately never forward its action, flags, URI or component.
        var next = new Intent().setClassName(context.getPackageName(), "org.projectnativ.app.NativActivity");
        if (old.getExtras() != null) next.putExtras(old.getExtras());
        next.putExtra("experimental_title", TITLE).putExtra("hosted_title", TITLE)
                .putExtra("vita_profile", profile).putExtra(EXTRA, packet)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return next;
    }

    public static Start consume(Context context, Bundle packet) throws IOException {
        Path file = ticket(context, packet);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ||
                !new UserProfiles(context).active().id().equals(packet.getString("profile")))
            throw unavailable();
        var args = GameExecArguments.fromNative(packet.getInt("count", -1), packet.getByteArray("arguments"));
        var launch = spec(context, packet.getString("build"));
        if (!Files.deleteIfExists(file)) throw unavailable();
        return new Start(launch.arguments().toArray(new String[0]), launch.environment(), args.startupHex());
    }

    private static IOException unavailable() {
        return new IOException("Final Fantasy's engine is unavailable for the current build.");
    }
}

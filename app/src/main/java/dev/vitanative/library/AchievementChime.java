package dev.vitanative.library;

import android.content.Context;
import android.system.Os;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Notification audio belongs to the selected Vita Native profile, not the game or its saves. */
public final class AchievementChime {
    private AchievementChime() {}

    private static String current(Context context, String profile) {
        if (profile != null && (profile.equals("default") || profile.matches("[a-f0-9-]{36}"))) return profile;
        return new UserProfiles(context).active().id();
    }

    private static Path path(Context context, String profile,int grade) {
        return context.getNoBackupFilesDir().toPath().resolve("achievement-sounds")
                .resolve(current(context,profile)+(grade==0?"":"-tier"+grade)+".pcm");
    }

    static short[] read(Context context,String profile){return read(context,profile,0);}
    static short[] read(Context context, String profile,int grade) {
        Path file = path(context, profile,grade);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return null;
        try (InputStream input = Files.newInputStream(file)) {
            return AchievementChimePcm.decode(input);
        } catch (IOException | SecurityException invalid) {
            return null;
        }
    }

    static void write(Context context,String profile,short[] pcm)throws IOException{write(context,profile,0,pcm);}
    static void write(Context context, String profile,int grade, short[] pcm) throws IOException {
        if(grade<0||grade>4)throw new IOException("Invalid trophy tier.");
        Path file = path(context, profile,grade);
        if (pcm == null) {
            Files.deleteIfExists(file);
            return;
        }
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), "sound-", ".tmp");
        try {
            Files.write(temp, AchievementChimePcm.encode(pcm));
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static void configureNative(Context context, String profile) {
        try {
            Os.setenv("VITANATIVE_TROPHY_CONFIG",path(context,profile,0).toString(),true);
            for(int grade=1;grade<=4;grade++){
                String key="VITANATIVE_TROPHY_TIER_"+grade;Os.unsetenv(key);
                if(TrophyNotificationSettings.available(context))
                    Os.setenv(key,path(context,profile,grade).toString(),true);
            }
        } catch (android.system.ErrnoException | SecurityException ignored) {
            // An unavailable profile sound leaves the built-in cue available.
        }
    }
}

package dev.vitanative.library;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Stores the selected profile and per-profile preferences. Hosted saves and trophies use stable profile IDs. */
public final class UserProfiles {
    private static final String DEFAULT = "default";
    private static final String NAME = "name.";
    private static final String VITA3K = "vita3k.";
    private static final Object INDEX_LOCK=new Object();

    record Profile(String id, String name, String vita3kFolder) {}

    private final Context context;
    private final SharedPreferences index;

    UserProfiles(Context context) {
        this.context = context;
        index = context.getSharedPreferences("profiles", Context.MODE_PRIVATE);
    }

    List<Profile> all() {
        List<Profile> profiles = new ArrayList<>();
        profiles.add(find(DEFAULT));
        index.getAll().keySet().stream()
                .filter(key -> key.startsWith(NAME) && !key.equals(NAME + DEFAULT))
                .map(key -> find(key.substring(NAME.length())))
                .filter(java.util.Objects::nonNull)
                .sorted(Comparator.comparing(Profile::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Profile::id))
                .forEach(profiles::add);
        return profiles;
    }

    private Profile find(String id) {
        if(id==null||!id.matches("default|[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))return null;
        String name = index.getString(NAME + id, DEFAULT.equals(id) ? "Default" : null);
        return name == null ? null : new Profile(id, name, index.getString(VITA3K + id, null));
    }

    public static String activeId(android.content.Context context) {
        return new UserProfiles(context).active().id();
    }

    Profile active() {
        Profile profile = find(index.getString("active", DEFAULT));
        return profile == null ? find(DEFAULT) : profile;
    }

    void switchTo(Profile profile) {
        synchronized(INDEX_LOCK){
            if(profile==null||find(profile.id())==null)throw new IllegalArgumentException("Profile no longer exists.");
            if(!index.edit().putString("active",profile.id()).commit())throw new IllegalStateException("Could not save active profile.");
        }
    }

    private String checkedName(String name,String exclude){
        String trimmed=name==null?"":name.trim();
        if(trimmed.isEmpty()||trimmed.length()>36||trimmed.codePoints().anyMatch(Character::isISOControl)
                ||all().stream().anyMatch(p->!p.id().equals(exclude)&&trimmed.equalsIgnoreCase(p.name())))
            throw new IllegalArgumentException("Enter a unique, non-empty profile name.");
        return trimmed;
    }
    void rename(Profile profile,String name){
        synchronized(INDEX_LOCK){
            if(find(profile.id())==null)throw new IllegalArgumentException("Profile no longer exists.");
            String checked=checkedName(name,profile.id());
            if(!index.edit().putString(NAME+profile.id(),checked).commit())throw new IllegalStateException("Could not save profile name.");
        }
    }

    private android.util.AtomicFile picture(Profile profile) {
        return new android.util.AtomicFile(new java.io.File(context.getFilesDir(),
                "avatar-" + java.util.UUID.nameUUIDFromBytes(profile.id().getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".png"));
    }

    android.graphics.Bitmap avatar(Profile profile) {
        try (var input = picture(profile).openRead()) {
            return android.graphics.BitmapFactory.decodeStream(input);
        } catch (java.io.IOException unavailable) {
            return null;
        }
    }

    void changePicture(Profile profile, android.net.Uri source) throws java.io.IOException {
        if(find(profile.id())==null||!active().id().equals(profile.id()))throw new java.io.IOException("Active profile changed.");
        var image = CustomCovers.preview(context, source);
        if(find(profile.id())==null||!active().id().equals(profile.id())){image.recycle();throw new java.io.IOException("Active profile changed.");}
        var file = picture(profile);
        var output = file.startWrite();
        try {
            if (!image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output))
                throw new java.io.IOException("Could not save the new profile picture.");
            file.finishWrite(output);
        } catch (java.io.IOException | RuntimeException failure) {
            file.failWrite(output);
            throw failure;
        } finally {
            image.recycle();
        }
    }

    void removePicture(Profile profile) { picture(profile).delete(); }

    void add(String name,String vita3kFolder){
        synchronized(INDEX_LOCK){
            String checked=checkedName(name,null),id=UUID.randomUUID().toString();
            if(!index.edit().putString(NAME+id,checked).putString(VITA3K+id,vita3kFolder)
                    .putString("active",id).commit())throw new IllegalStateException("Could not create profile.");
        }
    }

    boolean canRemove(Profile profile){return profile!=null&&!DEFAULT.equals(profile.id())&&find(profile.id())!=null;}

    /** The reviewed UI holds all relevant title locks. Remove the profile
     * identity/settings only; original saves and trophies remain on disk. */
    void remove(Profile profile){
        synchronized(INDEX_LOCK){
            if(!canRemove(profile)||!active().id().equals(profile.id()))throw new IllegalStateException("Active profile changed.");
            if(!index.edit().putString("active",DEFAULT).remove(NAME+profile.id()).remove(VITA3K+profile.id()).commit())
                throw new IllegalStateException("Could not remove profile.");
            // Identity is already committed. Best-effort cleanup cannot
            // misreport a successful removal as if the profile still exists.
            try{removePicture(profile);}catch(RuntimeException unavailable){}
            try{context.deleteSharedPreferences(settingsFile(profile.id()));}catch(RuntimeException unavailable){}
            for(int grade=0;grade<=4;grade++)try{AchievementChime.write(context,profile.id(),grade,null);}
            catch(java.io.IOException|RuntimeException unavailable){/* Orphan cue remains inaccessible. */}
        }
    }

    SharedPreferences settings() { return settings(active()); }

    SharedPreferences settingsForNoticeProfile(String id) {
        if (id == null) return settings();
        if (!DEFAULT.equals(id) && !id.matches("[a-f0-9-]{36}")) return null;
        Profile profile = find(id);
        return profile == null ? null : settings(profile);
    }

    SharedPreferences settings(Profile profile) {
        return context.getSharedPreferences(settingsFile(profile.id()), Context.MODE_PRIVATE);
    }

    // The Default profile still uses the original preference file so existing installs retain their settings.
    private String settingsFile(String id) {
        return DEFAULT.equals(id) ? "library" : "profile." + id;
    }
}

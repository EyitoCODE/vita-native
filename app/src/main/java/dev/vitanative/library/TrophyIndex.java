package dev.vitanative.library;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.LinkedHashMap;
import java.util.Map;

/** Disposable per-profile local SQLite index, derived only from the native
 * NTR1 progress and locally readable TRP definitions. Never changes awards. */
final class TrophyIndex {
    private TrophyIndex(){}
    static Map<String,Integer> refresh(Context c,String profile,Map<Game,TrophyCatalog.View> views)throws IOException{
        if(!profile.matches("default|[a-f0-9-]{36}")||!new UserProfiles(c).active().id().equals(profile))
            throw new IOException("Profile changed.");
        var dir=c.getNoBackupFilesDir().toPath().resolve("trophy-index");
        Files.createDirectories(dir);
        if(!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS))throw new IOException("Index folder unavailable.");
        var file=dir.resolve(profile+".sqlite");
        if(Files.isSymbolicLink(file))throw new IOException("Index location unavailable.");
        try(SQLiteDatabase db=SQLiteDatabase.openOrCreateDatabase(file.toFile(),null)){
            db.execSQL("CREATE TABLE IF NOT EXISTS trophies (title TEXT NOT NULL, trophy_set TEXT NOT NULL, trophy_id INTEGER NOT NULL, grade TEXT, name TEXT, detail TEXT, state TEXT, hidden INTEGER, unlocked_ms INTEGER, PRIMARY KEY(title,trophy_set,trophy_id))");
            db.execSQL("CREATE TABLE IF NOT EXISTS games (title TEXT PRIMARY KEY, partial INTEGER NOT NULL)");
            db.beginTransaction();
            try{
                // Only the disposable derived cache for this profile is replaced.
                db.delete("trophies",null,null);db.delete("games",null,null);
                for(var e:views.entrySet()){
                    String title=e.getKey().titleId();var v=e.getValue();
                    db.execSQL("INSERT INTO games(title,partial) VALUES(?,?)",new Object[]{title,v.partial()?1:0});
                    for(var t:v.trophies())db.execSQL("INSERT INTO trophies(title,trophy_set,trophy_id,grade,name,detail,state,hidden,unlocked_ms) VALUES(?,?,?,?,?,?,?,?,?)",
                            new Object[]{title,t.set(),t.id(),t.grade(),t.name(),t.detail(),t.state().name(),t.concealed()?1:0,t.unlockedAtMillis()});
                }
                if(!new UserProfiles(c).active().id().equals(profile))throw new IOException("Profile changed.");
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
            Map<String,Integer> totals=new LinkedHashMap<>();
            try(var cursor=db.rawQuery("SELECT grade,COUNT(*) FROM trophies WHERE state='UNLOCKED' GROUP BY grade",null)){
                while(cursor.moveToNext())totals.put(cursor.getString(0),cursor.getInt(1));
            }
            return Map.copyOf(totals);
        }catch(android.database.SQLException unavailable){throw new IOException("Local trophy index unavailable.",unavailable);}
    }
}

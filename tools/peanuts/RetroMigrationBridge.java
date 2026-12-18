package dev.nxnative.android;

import android.content.Context;
import java.io.*;
import java.util.*;

public final class RetroMigrationBridge {
    private RetroMigrationBridge(){}
    public static String packTitle(File file)throws IOException{return PackZip.titleOf(file);}
    public static boolean hasGame(Context c,String id){for(Game g:Game.load(c))if(g.titleId.equalsIgnoreCase(id))return true;return false;}
    public static Map<String,String> catalog(Context c){
        Map<String,String> ready=new LinkedHashMap<>();
        for(Game g:Game.load(c))if(Game.ready(g))ready.put(g.titleId.toUpperCase(Locale.ROOT),g.name);
        return ready;
    }
    public static String importSave(Context c,String id,File archive)throws IOException{
        Game g=null;
        for(Game x:Game.load(c))if(x.titleId.equalsIgnoreCase(id)){if(g!=null)throw new IOException("Multiple game entries; import the save manually.");g=x;}
        if(g==null||!Game.ready(g))throw new IOException("Game is not ready. Import its matching pack first.");
        if(UserSaves.several(c,g)||UserSaves.removed(c,g))throw new IOException("Multiple users; import the save manually.");
        if(SaveUi.busy(id)||SaveUi.gameRunning(c,g))throw new IOException("Close the game and save operations first.");
        File dest=UserSaves.save(c,g);
        if(dest==null||!SaveStore.inside(dest,AppStorage.root(c)))throw new IOException("Custom save location; import manually.");
        if(SaveStore.hasFiles(dest)||SaveStore.hasFiles(SaveStore.device(dest))||SaveStore.pending(dest))throw new IOException("Existing save; not overwritten.");
        File stage=new File(c.getCacheDir(),"retro-migrate-"+UUID.randomUUID());
        try(InputStream in=new FileInputStream(archive)){
            SaveZip.unpack(in,stage);
            File from=SaveZip.importRoot(stage);
            // Recheck immediately before the upstream locked, checked restore.
            if(SaveStore.hasFiles(dest)||SaveStore.hasFiles(SaveStore.device(dest))||SaveStore.pending(dest))throw new IOException("Existing save; not overwritten.");
            final Game game=g;
            UserSaves.locked(c,game,dest,()->SaveStore.restore(from,dest,SaveUi.appBackups(c,game),SaveUi.stamp()));
            return "Save imported";
        }finally{SaveStore.deleteTree(stage);}
    }
}

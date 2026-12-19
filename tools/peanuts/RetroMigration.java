package dev.peanuts.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import android.widget.TextView;
import android.widget.ScrollView;
import dev.peanuts.PeanutsPrefs;
import dev.peanuts.pack.FirstImport;
import dev.peanuts.pack.PackImport;
import dev.nxnative.android.RetroMigrationBridge;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.regex.*;

public final class RetroMigration {
    private static final int GAMES=19401, EXPORTS=19402;
    private static final Handler UI=new Handler(Looper.getMainLooper());
    private static boolean working;
    private static final Pattern SAVE=Pattern.compile("save-([0-9a-fA-F]{16})-.+\\.zip",Pattern.CASE_INSENSITIVE);
    private static final class Item {
        final String id; final File src; final boolean save;
        Item(String id, File src, boolean save){this.id=id;this.src=src;this.save=save;}
    }
    private RetroMigration(){}
    public static void open(Activity a){
        if(working){Toast.makeText(a,"Import already running.",Toast.LENGTH_SHORT).show();return;}
        new AlertDialog.Builder(a).setTitle("Import Switch games and saves")
          .setMessage("Keep your original app installed. In it, export the compiled packs (game > Storage > Export pack) and save backup ZIPs into a shared folder. Add your original game files or exported .nup directory first. We match packs by title and build, copy compatible data, and never replace existing packs or saves. Import keys/firmware separately if needed.")
          .setNeutralButton("1. Add games",(d,w)->pick(a,GAMES))
          .setPositiveButton("2. Import exports",(d,w)->pick(a,EXPORTS))
          .setNegativeButton("Cancel",null).show();
    }
    private static void pick(Activity a,int req){
        if(!Environment.isExternalStorageManager()){LibrarySettings.askAccess(a,"Allow file access to import from your shared game and export folders, then reopen migration.");return;}
        LibrarySettings.pickFolder(a,req,req==GAMES?"Choose your game folder":"Choose the shared export folder");
    }
    static boolean result(Activity a,int req,int result,Intent data){
        if(req!=GAMES&&req!=EXPORTS)return false;
        if(result!=Activity.RESULT_OK||data==null||data.getData()==null)return true;
        String path=Upstream.treeToPath(data.getData());
        if(path==null){message(a,"Folder not available","Choose a local shared folder, not Android/data or a cloud provider.");return true;}
        File dir=new File(path);
        if(!dir.isDirectory()||!dir.canRead()){message(a,"Folder not readable","Choose a shared folder that this app is allowed to read.");return true;}
        if(req==GAMES){
            List<String> dirs=new ArrayList<>(PeanutsPrefs.gameDirs(a));
            if(!dirs.contains(path)){dirs.add(path);PeanutsPrefs.gameDirs(a,dirs);}
            Library.rescan(a);
            message(a,"Game folder added","Wait for the library to finish scanning. Then reopen Import Switch games and saves and choose your export folder.");
        }else if(!working){
            waitScan(a,dir,0);
        }
        return true;
    }
    private static void waitScan(Activity a,File dir,int attempts){
        if(a.isFinishing()||a.isDestroyed())return;
        Library lib=Library.now();
        if(lib==null||lib.scanningNow()){
            if(attempts>=120){message(a,"Library not ready","Return to the engine home, let the scan finish, and try again.");return;}
            UI.postDelayed(()->waitScan(a,dir,attempts+1),500);return;
        }
        List<LibraryScanner.Title> snapshot=new ArrayList<>(Library.titlesNow());
        Map<String,LibraryScanner.Title> titles=new HashMap<>();
        for(LibraryScanner.Title t:snapshot)titles.put(t.titleId.toUpperCase(Locale.ROOT),t);
        working=true;
        AlertDialog progress=new AlertDialog.Builder(a).setTitle("Reading exports").setMessage("Finding packs and saves…").setCancelable(false).show();
        new Thread(()->{
            List<Item> items=new ArrayList<>();List<String> notes=new ArrayList<>();
            try{scan(dir,dir.getCanonicalFile(),0,new int[]{0},items,notes);}catch(Exception e){notes.add("Could not finish reading folder: "+e.getMessage());}
            UI.post(()->{
                working=false;progress.dismiss();if(a.isFinishing()||a.isDestroyed())return;
                review(a,items,notes,titles);
            });
        },"retro-migration-scan").start();
    }
    private static void scan(File f,File root,int depth,int[] counted,List<Item> items,List<String> notes)throws IOException{
        if(depth>5||++counted[0]>10000)return;
        File canonical=f.getCanonicalFile();
        if(!canonical.equals(root)&&!canonical.getPath().startsWith(root.getPath()+File.separator))return;
        if(f.isDirectory()){
            if(new File(f,"pack.tsv").isFile()){
                try{addPack(f,items);}catch(Exception e){notes.add(f.getName()+": "+e.getMessage());}return;
            }
            File[] children=f.listFiles();if(children!=null){Arrays.sort(children,Comparator.comparing(File::getName));for(File c:children)scan(c,root,depth+1,counted,items,notes);}
        }else if(f.isFile()){
            String name=f.getName();
            Matcher save=SAVE.matcher(name);
            if(save.matches())items.add(new Item(save.group(1).toUpperCase(Locale.ROOT),f,true));
            else if(name.toLowerCase(Locale.ROOT).startsWith("peanuts-pack-")&&name.toLowerCase(Locale.ROOT).endsWith(".zip")){
                try{addPack(f,items);}catch(Exception e){notes.add(name+": "+e.getMessage());}
            }
        }
    }
    private static void addPack(File f,List<Item> items)throws IOException{
        String id=RetroMigrationBridge.packTitle(f);
        if(!id.matches("[0-9A-F]{16}"))throw new IOException("Invalid game title ID.");
        items.add(new Item(id,f,false));
    }
    private static void review(Activity a,List<Item> items,List<String> notes,Map<String,LibraryScanner.Title> titles){
        Map<String,Integer> counts=new HashMap<>();
        for(Item i:items)counts.merge(i.id+":"+i.save,1,Integer::sum);
        List<Item> valid=new ArrayList<>();
        StringBuilder summary=new StringBuilder();
        for(Item i:items){
            LibraryScanner.Title t=titles.get(i.id);
            String name=t==null?i.id:t.name;
            String reason=null;
            if(counts.get(i.id+":"+i.save)>1)reason="multiple exports; import the desired one manually";
            else if(t==null&&!(i.save&&RetroMigrationBridge.hasGame(a,i.id)))reason="game files not found; add the matching game first";
            else if(!i.save&&t!=null&&t.status==LibraryScanner.Status.READY)reason="already built; skipped";
            else if(!i.save&&t!=null&&t.status!=LibraryScanner.Status.BUILD)reason="unsupported game";
            if(reason!=null)notes.add(name+": "+reason);
            else{valid.add(i);summary.append(i.save?"Save: ":"Pack: ").append(name).append("\n");}
        }
        if(valid.isEmpty()){message(a,"Nothing ready to import",notes.isEmpty()?"No Peanuts pack or save ZIPs in this folder.":String.join("\n",notes));return;}
        if(!notes.isEmpty())summary.append("\nSkipped:\n").append(String.join("\n",notes));
        summary.append("\n\nOriginal files stay untouched. Saves are only restored to an empty, single-user save slot. Continue?");
        new AlertDialog.Builder(a).setTitle("Review migration").setMessage(summary.toString())
          .setNegativeButton("Cancel",null).setPositiveButton("Import",(d,w)->run(a,valid,notes,titles)).show();
    }
    private static void run(Activity a,List<Item> items,List<String> notes,Map<String,LibraryScanner.Title> titles){
        if(working)return;working=true;
        List<Item> ordered=new ArrayList<>(items);
        ordered.sort(Comparator.comparing(i->i.save));
        AlertDialog wait=new AlertDialog.Builder(a).setTitle("Importing library").setMessage("Checking files…").setCancelable(false).show();
        Map<String,String> names=new HashMap<>(Upstream.profiles());
        Map<String,FirstImport.Other> where=new HashMap<>();
        for(LibraryScanner.Title t:titles.values()){names.put(t.titleId,t.name);where.put(t.titleId,t.status==LibraryScanner.Status.READY?FirstImport.Other.BUILT:FirstImport.Other.TO_BUILD);}
        PackImport.Titles lookup=new PackImport.Titles(){
            public String name(String id){return names.get(id);}
            public FirstImport.Other where(String id){return where.getOrDefault(id,FirstImport.Other.NOT_LISTED);}
        };
        // Prepare jobs and imports share upstream's per-title exclusion. Apply one title at a time.
        next(a,ordered,0,notes,titles,lookup,wait);
    }
    private static void next(Activity a,List<Item> items,int at,List<String> notes,Map<String,LibraryScanner.Title> titles,PackImport.Titles lookup,AlertDialog wait){
        if(at>=items.size()||a.isFinishing()||a.isDestroyed()){
            working=false;try{wait.dismiss();}catch(RuntimeException ignored){}
            if(!a.isFinishing()&&!a.isDestroyed()){Library.rescan(a);message(a,"Migration report",String.join("\n",notes));}
            return;
        }
        Item i=items.get(at);LibraryScanner.Title t=titles.get(i.id);
        String name=t==null?i.id:t.name;
        wait.setMessage((at+1)+"/"+items.size()+" · "+name+"\n"+(i.save?"Restoring save":"Checking and copying compiled pack"));
        FirstImport.Game game=null;
        if(!i.save){
            Library lib=Library.now();
            String[] refusal=PackImportUi.refusal(a,lib,t,i.id);
            if(refusal!=null){notes.add(name+": "+refusal[1]);UI.post(()->next(a,items,at+1,notes,titles,lookup,wait));return;}
            game=PackImportUi.game(a,t,GameSheet.storedUpdate(a,t));
            if(new File(game.target,"pack.tsv").exists()||!PackImport.take(i.id)){
                notes.add(name+": existing pack or active job; skipped");UI.post(()->next(a,items,at+1,notes,titles,lookup,wait));return;
            }
        }
        FirstImport.Game target=game;
        new Thread(()->{
            String result;
            try{
                if(i.save)result=RetroMigrationBridge.importSave(a.getApplicationContext(),i.id,i.src);
                else{PackImport.Done done=PackImport.run(a.getApplicationContext(),target,i.src,lookup);result=done.listed?"Pack imported — ready to play":done.text;}
            }catch(Exception e){result="Skipped: "+e.getMessage();}
            String line=name+": "+result;
            UI.post(()->{notes.add(line);next(a,items,at+1,notes,titles,lookup,wait);});
        },"retro-migration-import").start();
    }
    private static void message(Activity a,String title,String text){
        if(!a.isFinishing()&&!a.isDestroyed())new AlertDialog.Builder(a).setTitle(title).setMessage(text).setPositiveButton("OK",null).show();
    }
}

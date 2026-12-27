package dev.peanuts.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.view.Display;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Toast;

/** Presentation bridge implemented in the outer RetroStream app. The native
 * host still owns its original SurfaceView; no capture, encoder or extra render.
 * The caller pauses the game before moving the surface during a running session. */
final class RetroDock {
    private final Activity activity;
    private final View root;
    private final SurfaceView surface;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Object bridge;
    private int wanted;
    private int mountedDisplay = -1;
    private boolean pending, warned;
    // Observe HDMI hot-plug only for a live, previously docked session.
    private boolean listening, mountedOnce;
    private int seenDisplay=-1, reconnectTries;
    private final Runnable reconnect=new Runnable() {
        @Override public void run() {
            if(!listening || !mountedOnce || activity.isFinishing() || activity.isDestroyed() || active()) return;
            int id=monitor();
            if(id>=0) {
                wanted=id;
                if(activity instanceof GameActivity && ((GameActivity)activity).restoreHdmiAutomatically()) return;
            }
            if(--reconnectTries>0) ui.postDelayed(this,1000);
        }
    };
    private void armReconnect() {
        if(!listening || !mountedOnce) return;
        ui.removeCallbacks(reconnect);
        reconnectTries=4;
        ui.postDelayed(reconnect,650);   // let Samsung finish switching its display mode first
    }
    private final DisplayManager.DisplayListener hotplug=new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {
            if(id==Display.DEFAULT_DISPLAY) return;
            seenDisplay=monitor(); armReconnect();
        }
        @Override public void onDisplayRemoved(int id) {
            if(id==Display.DEFAULT_DISPLAY) return;
            seenDisplay=monitor(); armReconnect();
        }
        @Override public void onDisplayChanged(int id) {
            if(id==Display.DEFAULT_DISPLAY) return;
            int now=monitor();
            if(now!=seenDisplay) { seenDisplay=now; armReconnect(); }
        }
    };
    private final Runnable thermal = new Runnable() {
        @Override public void run() {
            if(!active() || activity.isFinishing()) return;
            Intent battery = activity.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int temp = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,-1);
            PowerManager pm = activity.getSystemService(PowerManager.class);
            boolean severe = Build.VERSION.SDK_INT>=29 && pm!=null && pm.getCurrentThermalStatus()>=PowerManager.THERMAL_STATUS_SEVERE;
            if ((temp>=430 || severe) && !warned) {
                warned=true;
                Log.w("RetroStreamDock","Warm dock session: battery tenths C="+temp+" severe="+severe);
                Toast.makeText(activity,"RetroStream: phone is hot. Pause and let it cool.",Toast.LENGTH_LONG).show();
            } else if(temp>=0 && temp<400 && !severe) warned=false;
            ui.postDelayed(this,10000);
        }
    };
    RetroDock(Activity a, View root, SurfaceView surface) {
        activity=a; this.root=root; this.surface=surface;
        wanted=a.getIntent().getIntExtra("rs_dock_display",-1);
        Object b=null;
        try {
            Class<?> c=Class.forName("com.tirso.tirsolador.SwitchDockBridge");
            b=c.getConstructor(Activity.class).newInstance(a);
        } catch(ReflectiveOperationException | RuntimeException e) { Log.w("RetroStreamDock","No presentation bridge",e); }
        bridge=b;
    }
    private Object call(String name,Class<?>[] signature,Object... args) {
        if(bridge==null) return null;
        try { return bridge.getClass().getMethod(name,signature).invoke(bridge,args); }
        catch(ReflectiveOperationException | RuntimeException e) { Log.w("RetroStreamDock",name,e); return null; }
    }
    private Object call(String name) { return call(name,new Class<?>[0]); }
    boolean active() { return Boolean.TRUE.equals(call("active")); }
    private int monitor() {
        DisplayManager dm=activity.getSystemService(DisplayManager.class);
        if(dm==null) return -1;
        int first=-1;
        for(Display d:dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if(!d.isValid() || d.getDisplayId()==Display.DEFAULT_DISPLAY || (d.getFlags()&Display.FLAG_PRIVATE)!=0) continue;
            if(d.getDisplayId()==wanted) return wanted;
            if(first<0) first=d.getDisplayId();
        }
        return first;
    }
    boolean initial() { return send(); }
    void request(int display) { wanted=display; pending=true; }
    boolean pending() { return pending; }
    boolean send() { return send(true); }
    boolean send(boolean showMessage) {
        pending=false;
        ui.removeCallbacks(reconnect);
        if(active()) return true;
        int id=monitor();
        if(id<0 || bridge==null) {
            if(showMessage) Toast.makeText(activity,"HDMI display unavailable — using phone",Toast.LENGTH_SHORT).show();
            return false;
        }
        boolean ok=Boolean.TRUE.equals(call(showMessage?"mount":"mountAutomatic",new Class<?>[]{View.class,SurfaceView.class,int.class,String.class},root,surface,id,activity.getIntent().getStringExtra("name")==null?"Switch":activity.getIntent().getStringExtra("name")));
        if(ok) {
            mountedDisplay=id; mountedOnce=true;
            Log.i("RetroStreamDock","Independent Switch presentation: display "+id);
            resume();
        } else if(showMessage) Toast.makeText(activity,"Independent HDMI unavailable — using phone",Toast.LENGTH_LONG).show();
        return ok;
    }
    /** Screen-shape settings must use the HDMI picture, not the rotated phone panel. */
    android.graphics.Rect pictureBounds() {
        if(!active()) return null;
        DisplayManager dm=activity.getSystemService(DisplayManager.class);
        Display d=dm==null ? null : dm.getDisplay(mountedDisplay);
        if(d==null || !d.isValid()) return null;
        Display.Mode mode=d.getMode();
        return new android.graphics.Rect(0,0,mode.getPhysicalWidth(),mode.getPhysicalHeight());
    }
    int displayId() { return active()?mountedDisplay:-1; }
    void resume() {
        call("resume");
        DisplayManager dm=activity.getSystemService(DisplayManager.class);
        if(!listening && dm!=null) { dm.registerDisplayListener(hotplug,ui); listening=true; }
        seenDisplay=monitor();
        if(!active() && seenDisplay>=0) armReconnect();
        ui.removeCallbacks(thermal); if(active()) ui.postDelayed(thermal,10000);
    }
    private void stopListening() {
        ui.removeCallbacks(reconnect);
        if(listening) {
            DisplayManager dm=activity.getSystemService(DisplayManager.class);
            if(dm!=null) dm.unregisterDisplayListener(hotplug);
            listening=false;
        }
    }
    void stop() { stopListening(); ui.removeCallbacks(thermal); call("stop"); }
    void rotate() { call("rotate"); }
    void release() { stopListening(); ui.removeCallbacksAndMessages(null); call("release"); }
}


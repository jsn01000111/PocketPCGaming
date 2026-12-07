package com.winlator.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Build;
import com.winlator.XServerDisplayActivity;
import com.winlator.container.*;
import com.winlator.core.*;
import com.winlator.xenvironment.RootFS;
import java.io.*;
import java.util.*;
import org.json.JSONObject;

/** Opt-in profiles; never modifies an existing shortcut until explicitly selected. */
public final class CompatibilityTools {
    static final String[] KEYS={"graphicsDriver","graphicsDriverConfig","dxwrapper","dxwrapperConfig","box64Preset","ppcResolution","screenSize","forceFullscreen","ppcDiagnostics","ppcFpsLimit","ppcHud"};
    private static final String BACKUP="ppcCompatibilityBackup";
    private static final StringBuilder LOG=new StringBuilder();
    private static final Callback<String> CAPTURE=CompatibilityTools::record;
    private static File logFile;
    private static boolean active;
    public static synchronized void record(String line){
        if(!active || line==null)return;
        // Keep logs private, bounded, and avoid recording obvious credentials.
        if(line.matches("(?is).*(password|token|authorization|cookie|steamguard).*"))return;
        LOG.append(line.length()>2048?line.substring(0,2048):line).append('\n');
        if(LOG.length()>64000)LOG.delete(0,LOG.length()-64000);
    }
    public static void begin(Activity a, Shortcut s){
        end();
        synchronized(CompatibilityTools.class){
            active=true; LOG.setLength(0); logFile=new File(a.getFilesDir(),"ppc-last-launch.txt");
            record("Launch: "+(s==null?"Windows desktop":s.name));
            if(s!=null){record("Executable: "+s.path);record("Graphics: "+s.getExtra("graphicsDriver",s.container.getGraphicsDriver()));record("DirectX: "+s.getExtra("dxwrapper",s.container.getDXWrapper()));record("Box64: "+s.getExtra("box64Preset",s.container.getBox64Preset()));}
        }
        if(s!=null && s.getExtra("ppcDiagnostics").equals("1"))ProcessHelper.addDebugCallback(CAPTURE);
    }
    public static void end(){
        ProcessHelper.removeDebugCallback(CAPTURE);
        synchronized(CompatibilityTools.class){if(active && logFile!=null)FileUtils.writeString(logFile,LOG.toString());active=false;}
    }
    static void message(Activity a,String title,String text){PocketGameSettings.dialog(a).setTitle(title).setMessage(text).setPositiveButton("Close",null).show();}
    private static File executable(Shortcut s){try{String p=WineUtils.dosToUnixPath(s.path,s.container);return p.isEmpty()?null:new File(p);}catch(RuntimeException e){return null;}}
    private static String architecture(File f){if(f==null||!f.isFile())return "Unknown";try(RandomAccessFile r=new RandomAccessFile(f,"r")){if(r.readUnsignedShort()!=0x4d5a||r.length()<64)return "Not a PE executable";r.seek(60);long off=Integer.toUnsignedLong(Integer.reverseBytes(r.readInt()));if(off>r.length()-6)return "Invalid PE";r.seek(off);if(r.readInt()!=0x50450000)return "Invalid PE";int m=Short.toUnsignedInt(Short.reverseBytes(r.readShort()));return m==0x14c?"x86 (32-bit)":m==0x8664?"x64 (64-bit)":m==0xaa64?"ARM64":"Other PE architecture";}catch(IOException e){return "Unreadable";}}
    private static void gpu(Activity a, java.util.function.Consumer<String> done){new Thread(()->{String result;try{result=GPUHelper.glGetRenderer(a.getApplicationContext());}catch(RuntimeException|LinkageError e){result="";}final String renderer=result;a.runOnUiThread(()->{if(!a.isFinishing()&&!a.isDestroyed())done.accept(renderer);});},"ppc-device-check").start();}
    public static void game(Activity a,Shortcut s,Runnable launch){
        String[] options={"Analyze executable / Steam launch","Automatic / balanced","Classic DirectX 9 (legacy DXVK)","Black screen recovery (WineD3D)","Alternative Vulkan (Vortek)","OpenGL / VirGL fallback","DirectX 12 (DXVK + bundled VKD3D)","Maximum performance","Enable diagnostic logging","View last launch log","Restore original profile","Manual settings (use existing game Settings)"};
        PocketGameSettings.dialog(a).setTitle("Game compatibility: "+s.name).setItems(options,(d,i)->{
            if(i==0){File f=executable(s);message(a,"Launch analysis","Path: "+s.path+"\nFile: "+(f!=null&&f.isFile()?"Present":"Not resolved (links/URLs may be valid)")+"\nArchitecture: "+architecture(f)+"\nArguments: "+s.getExtra("execArgs")+"\nWorking directory: "+(f==null?"Unknown":f.getParent())+"\nSteam: ownership, client requirements and DRM are not verified. Check launch logs.");}
            else if(i>=1&&i<=7)gpu(a,r->profile(a,s,i,r,launch));
            else if(i==8){backup(s);s.putExtra("ppcDiagnostics","1");s.saveData();launch.run();}
            else if(i==9)logs(a);
            else if(i==10)restore(a,s);
            else message(a,"Manual configuration","Open the existing game Settings menu to customize drivers, Wine components and launch arguments.");
        }).show();
    }
    static void backup(Shortcut s){if(!s.getExtra(BACKUP).isEmpty())return;JSONObject j=new JSONObject();try{for(String k:KEYS)j.put(k,s.getExtra(k,"\u0001"));s.putExtra(BACKUP,j.toString());}catch(Exception e){throw new IllegalStateException(e);}}
    private static void restore(Activity a,Shortcut s){try{String raw=s.getExtra(BACKUP);if(raw.isEmpty()){message(a,"Restore","No saved original profile.");return;}JSONObject j=new JSONObject(raw);for(String k:KEYS){String v=j.getString(k);s.putExtra(k,v.equals("\u0001")?null:v);}s.putExtra(BACKUP,null);s.saveData();message(a,"Restore","Original shortcut settings restored. Shared container DLLs are reconciled by the existing engine on launch.");}catch(Exception e){message(a,"Restore failed",e.toString());}}
    private static void profile(Activity a,Shortcut s,int i,String renderer,Runnable launch){
        boolean adreno=renderer.toLowerCase(Locale.ROOT).contains("adreno");
        String driver=(adreno&&i!=4?"turnip":"vortek")+","+(i==5?"virgl":"gladio");
        String dx=(i==3||i==5)?"wined3d":"dxvk";
        String version=i==2?"1.10.3":"2.4.1";
        String preset=(i==3||i==5)?"STABILITY":i==7?"PERFORMANCE":"CONSERVATIVE";
        PocketGameSettings.dialog(a).setTitle("Apply test profile?").setMessage("GPU: "+(renderer.isEmpty()?"Unknown":renderer)+"\nDriver: "+driver+"\nDirectX: "+dx+"\nBox64: "+preset+"\nOriginal settings are backed up. This is a test recommendation, not a compatibility guarantee.").setNegativeButton("Cancel",null).setPositiveButton("Apply & launch",(d,w)->{
            backup(s);s.putExtra("graphicsDriver",driver);s.putExtra("graphicsDriverConfig","|");s.putExtra("dxwrapper",dx);s.putExtra("dxwrapperConfig",(dx.equals("dxvk")?"version="+version:"")+"|version=2.14.1");s.putExtra("box64Preset",preset);s.putExtra("ppcResolution","manual");s.putExtra("screenSize",i==3||i==5?"800x600":"1280x720");s.putExtra("forceFullscreen","0");s.putExtra("ppcDiagnostics","1");s.saveData();launch.run();
        }).show();
    }
    public static void runtime(Activity a,Shortcut s){
        String[] keys={"direct3d","directsound","directmusic","directshow","directplay","xaudio","vcrun2005","vcrun2010","wmdecoder"};
        KeyValueSet current=new KeyValueSet(s.getExtra("wincomponents",s.container.getWinComponents()));boolean[] checked=new boolean[keys.length];for(int i=0;i<keys.length;i++)checked[i]=current.get(keys[i]).equals("1");
        PocketGameSettings.dialog(a).setTitle("Runtime Manager — bundled components").setMultiChoiceItems(keys,checked,(d,i,v)->checked[i]=v).setNegativeButton("Cancel",null).setPositiveButton("Save for next launch",(d,w)->{StringBuilder b=new StringBuilder();for(int i=0;i<keys.length;i++){if(i>0)b.append(',');b.append(keys[i]).append('=').append(checked[i]?1:0);}s.putExtra("wincomponents",b.toString());s.saveData();message(a,"Runtime settings saved","The existing engine applies these bundled components on next launch. Other redistributables must be installed from legitimate installers using Windows desktop.");}).show();
    }
    public static void logs(Activity a){File f=new File(a.getFilesDir(),"ppc-last-launch.txt");String value=f.isFile()?FileUtils.readString(f):"No completed launch recorded yet.";message(a,"Last launch log (private)",value==null?"Unreadable log":value);}
    public static void engine(Activity a,ContainerManager manager){PocketGameSettings.dialog(a).setTitle("Engine Manager").setItems(new String[]{"Device and runtime checks","Last launch log","Open Windows desktop / install EXE or MSI"},(d,i)->{if(i==1)logs(a);else if(i==2){ArrayList<Container> cs=manager.getContainers();if(cs.isEmpty()){message(a,"Windows desktop","Create a container first.");return;}String[] names=new String[cs.size()];for(int n=0;n<names.length;n++)names[n]=cs.get(n).getName();PocketGameSettings.dialog(a).setTitle("Select container").setItems(names,(dd,n)->{Intent intent=new Intent(a,XServerDisplayActivity.class);intent.putExtra("container_id",cs.get(n).id);a.startActivity(intent);}).show();}else gpu(a,r->{RootFS root=RootFS.find(a);File dir=root.getRootDir();StringBuilder b=new StringBuilder(Build.MODEL+"\nGPU: "+r+"\nABI: "+Arrays.toString(Build.SUPPORTED_ABIS)+"\nRootFS marker: "+root.getVersion()+"\nFree storage: "+(dir.getUsableSpace()/1048576)+" MiB");for(String p:new String[]{"usr/local/bin/box64","opt/wine/bin/wine"})b.append("\n").append(p).append(": ").append(new File(dir,p).isFile()?"Present":"Not found (may be installed on demand)");message(a,"Engine checks (presence only)",b.toString());});}).show();}
}

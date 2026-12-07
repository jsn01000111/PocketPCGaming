package com.winlator.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Presentation;
import android.content.*;
import android.hardware.display.DisplayManager;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import android.graphics.Color;
import androidx.preference.PreferenceManager;
import com.winlator.R;
import java.util.ArrayList;

/** Android display diagnostics. Does not enable hardware video output. */
public final class ExternalDisplayManager {
    private final Activity activity;
    private final DisplayManager manager;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView report;
    private Presentation test;
    private AlertDialog dialog;
    private boolean listening;
    private final DisplayManager.DisplayListener listener = new DisplayManager.DisplayListener() {
        public void onDisplayAdded(int id) { refresh(); }
        public void onDisplayRemoved(int id) { refresh(); }
        public void onDisplayChanged(int id) { refresh(); }
    };
    private ExternalDisplayManager(Activity a) {
        activity=a; manager=(DisplayManager)a.getSystemService(Context.DISPLAY_SERVICE);
        prefs=PreferenceManager.getDefaultSharedPreferences(a);
    }
    public static void show(Activity a) { new ExternalDisplayManager(a).open(); }
    private void open() {
        LinearLayout layout=new LinearLayout(activity); layout.setOrientation(1);
        int pad=(int)(16*activity.getResources().getDisplayMetrics().density); layout.setPadding(pad,pad,pad,pad);
        layout.setBackgroundColor(Color.rgb(15,23,35));
        report=new TextView(activity); report.setTextColor(Color.WHITE); report.setTextIsSelectable(true); layout.addView(report);
        Switch enabled=new Switch(activity); enabled.setText("Use external monitor for gameplay"); enabled.setTextColor(Color.WHITE);
        enabled.setChecked(PocketSettings.isUseExternalMonitor(prefs));
        enabled.setOnCheckedChangeListener((v,b)->prefs.edit().putBoolean(PocketSettings.KEY_USE_EXTERNAL_MONITOR,b).apply()); layout.addView(enabled);
        button(layout,"Scan displays",()->refresh()); button(layout,"Preferred monitor",()->choose());
        button(layout,"Test external display (15 seconds)",()->test());
        button(layout,"Copy diagnostics",()->{ ((android.content.ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Display diagnostics",report.getText())); Toast.makeText(activity,"Diagnostics copied",Toast.LENGTH_SHORT).show(); });
        button(layout,"Android display settings",()->settings(Settings.ACTION_DISPLAY_SETTINGS));
        button(layout,"Wireless display settings",()->settings(Settings.ACTION_CAST_SETTINGS));
        ScrollView scroll=new ScrollView(activity); scroll.addView(layout);
        dialog=new AlertDialog.Builder(activity,R.style.PocketCompatibilityDialog).setTitle("External Display Manager").setView(scroll).setPositiveButton("Close",null).create();
        dialog.setOnDismissListener(d->{handler.removeCallbacksAndMessages(null); stopTest(); if(listening){manager.unregisterDisplayListener(listener);listening=false;}});
        dialog.show(); if(manager!=null){manager.registerDisplayListener(listener,handler);listening=true;} refresh();
    }
    private void button(LinearLayout l,String title,Runnable action){Button b=new Button(activity);b.setText(title);b.setTextColor(0xff5eead4);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff233544));b.setOnClickListener(v->action.run());l.addView(b);}
    private void settings(String action){try{activity.startActivity(new Intent(action));}catch(ActivityNotFoundException|SecurityException e){Toast.makeText(activity,"Settings unavailable on this device",Toast.LENGTH_LONG).show();}}
    private void refresh(){
        StringBuilder b=new StringBuilder(Build.MANUFACTURER+" "+Build.MODEL+" / Android "+Build.VERSION.RELEASE+"\n");
        Display selected=ExternalDisplayController.selectDisplay(activity,manager);
        b.append(selected==null?"No presentation-capable external display detected.\nCheck cable, adapter, monitor input or system mirroring.\n":"Selected: "+selected.getName()+"\n");
        b.append("Preferred: ").append(prefs.getString("ppc_preferred_display_name", "").isEmpty()?"Automatic":prefs.getString("ppc_preferred_display_name", "")).append("\n\nAndroid visible displays:\n");
        if(manager!=null) for(Display d:manager.getDisplays()){
            Display.Mode m=d.getMode(); b.append("#").append(d.getDisplayId()).append(" ").append(d.getName()).append("\n").append(m.getPhysicalWidth()).append(" x ").append(m.getPhysicalHeight()).append(" @ ").append(m.getRefreshRate()).append(" Hz\nPresentation flag: ").append((d.getFlags()&Display.FLAG_PRESENTATION)!=0).append("; valid: ").append(d.isValid()).append("; state: ").append(d.getState()).append("\n\n");
        }
        report.setText(b.toString());
    }
    private void choose(){ArrayList<String> names=new ArrayList<>();names.add("Automatic");if(manager!=null)for(Display d:manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION))if(d.isValid()&&d.getDisplayId()!=Display.DEFAULT_DISPLAY)names.add(d.getName());new AlertDialog.Builder(activity,R.style.PocketCompatibilityDialog).setTitle("Preferred monitor").setItems(names.toArray(new String[0]),(d,i)->{prefs.edit().putString("ppc_preferred_display_name",i==0?"":names.get(i)).apply();refresh();}).show();}
    private void stopTest(){if(test!=null){try{test.dismiss();}catch(RuntimeException ignored){}test=null;}}
    private void test(){stopTest();Display d=ExternalDisplayController.selectDisplay(activity,manager);if(d==null){Toast.makeText(activity,"No eligible external display",Toast.LENGTH_LONG).show();return;}try{
        test=new Presentation(activity,d,android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout panel=new LinearLayout(test.getContext());panel.setOrientation(1);panel.setBackgroundColor(Color.BLACK);
        TextView title=new TextView(test.getContext());title.setText("Pocket PC Gaming — DISPLAY TEST\n"+d.getName()+"\nCloses automatically in 15 seconds");title.setGravity(Gravity.CENTER);title.setTextColor(Color.WHITE);title.setTextSize(24);panel.addView(title,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout bars=new LinearLayout(test.getContext());for(int c:new int[]{Color.RED,Color.GREEN,Color.BLUE,Color.WHITE,Color.YELLOW,Color.CYAN}){View v=new View(test.getContext());v.setBackgroundColor(c);bars.addView(v,new LinearLayout.LayoutParams(0,-1,1));}panel.addView(bars,new LinearLayout.LayoutParams(-1,0,1));test.setContentView(panel);test.show();final Presentation current=test;handler.postDelayed(()->{if(test==current)stopTest();},15000);
        }catch(RuntimeException e){stopTest();Toast.makeText(activity,"Display test failed: "+e.getClass().getSimpleName(),Toast.LENGTH_LONG).show();}}
}

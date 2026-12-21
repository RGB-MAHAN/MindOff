package com.mindoff.app;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import org.json.JSONObject;

public class ReminderReceiver extends BroadcastReceiver {
    static final String CHANNEL = "mindoff_reminders";
    @Override public void onReceive(Context context, Intent intent) {
        String action=intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) { rescheduleFromState(context); return; }
        String title = intent.getStringExtra("title");
        String body = intent.getStringExtra("body");
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel(CHANNEL, "MindOff reminders", NotificationManager.IMPORTANCE_DEFAULT));
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new android.app.Notification.Builder(context, CHANNEL) : new android.app.Notification.Builder(context);
        b.setSmallIcon(com.mindoff.app.R.drawable.mindoff_logo).setContentTitle(title).setContentText(body).setAutoCancel(true);
        nm.notify(intent.getIntExtra("nid", 100), b.build());
    }

    private static void rescheduleFromState(Context c) {
        try {
            String raw=new MainActivity.MindDb(c).read(); if(raw==null||raw.isEmpty())return;
            JSONObject root=new JSONObject(raw), s=root.optJSONObject("settings"); if(s==null)return;
            JSONObject n=s.optJSONObject("notifications"); if(n==null||!n.optBoolean("enabled",true))return;
            String days="0,1,2,3,4,5,6"; org.json.JSONArray a=n.optJSONArray("days"); if(a!=null){StringBuilder b=new StringBuilder();for(int i=0;i<a.length();i++){if(i>0)b.append(',');b.append(a.optInt(i));}days=b.toString();}
            scheduleWeekly(c,"think","MindOff • زمان فکر کردن","وقتشه به فکرهایی که ذخیره کردی رسیدگی کنی.",Integer.parseInt(n.optString("thinkTime","19:00").split(":")[0]),Integer.parseInt(n.optString("thinkTime","19:00").split(":")[1]),days,n.optBoolean("think",true));
            scheduleWeekly(c,"sleep","MindOff • آماده‌سازی خواب","وقتشه آروم‌تر بشی و برای خواب آماده شی 🌙",Integer.parseInt(n.optString("sleepTime","23:00").split(":")[0]),Integer.parseInt(n.optString("sleepTime","23:00").split(":")[1]),days,n.optBoolean("sleep",true));
            scheduleWeekly(c,"wake","MindOff • شروع روز","صبح بخیر ☀️ روزت رو ساده شروع کن.",Integer.parseInt(n.optString("wakeTime","07:00").split(":")[0]),Integer.parseInt(n.optString("wakeTime","07:00").split(":")[1]),days,n.optBoolean("wake",true));
        } catch(Exception ignored){}
    }

    static void schedule(Context c, String id, String title, String body, int hour, int minute, boolean enabled) {
        AlarmManager am = (AlarmManager)c.getSystemService(Context.ALARM_SERVICE);
        int nid = Math.abs(id.hashCode()) % 100000 + 100;
        Intent i = new Intent(c, ReminderReceiver.class).putExtra("title", title).putExtra("body", body).putExtra("nid", nid);
        PendingIntent pi = PendingIntent.getBroadcast(c, nid, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.cancel(pi);
        if (!enabled) return;
        if (Build.VERSION.SDK_INT >= 26) ((NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE)).createNotificationChannel(new NotificationChannel(CHANNEL, "MindOff reminders", NotificationManager.IMPORTANCE_DEFAULT));
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, hour); cal.set(java.util.Calendar.MINUTE, minute); cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) cal.add(java.util.Calendar.DAY_OF_YEAR, 1);
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), AlarmManager.INTERVAL_DAY, pi);
    }

    static void scheduleWeekly(Context c, String id, String title, String body, int hour, int minute, String daysCsv, boolean enabled) {
        AlarmManager am=(AlarmManager)c.getSystemService(Context.ALARM_SERVICE);
        String[] parts=(daysCsv==null?"0,1,2,3,4,5,6":daysCsv).split(",");
        java.util.HashSet<Integer> wanted=new java.util.HashSet<>();
        for(String p:parts) try{wanted.add(Integer.parseInt(p.trim()));}catch(Exception ignored){}
        for(int day=0;day<7;day++){
            int nid=Math.abs((id+":"+day).hashCode())%100000+200000;
            Intent i=new Intent(c,ReminderReceiver.class).putExtra("title",title).putExtra("body",body).putExtra("nid",nid);
            PendingIntent pi=PendingIntent.getBroadcast(c,nid,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            am.cancel(pi);
            if(!enabled||!wanted.contains(day)) continue;
            java.util.Calendar cal=java.util.Calendar.getInstance();
            cal.set(java.util.Calendar.DAY_OF_WEEK, day==0?java.util.Calendar.SUNDAY:day+1);
            cal.set(java.util.Calendar.HOUR_OF_DAY,hour);cal.set(java.util.Calendar.MINUTE,minute);cal.set(java.util.Calendar.SECOND,0);cal.set(java.util.Calendar.MILLISECOND,0);
            if(cal.getTimeInMillis()<=System.currentTimeMillis())cal.add(java.util.Calendar.DAY_OF_YEAR,7);
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP,cal.getTimeInMillis(),AlarmManager.INTERVAL_DAY*7L,pi);
        }
    }
}

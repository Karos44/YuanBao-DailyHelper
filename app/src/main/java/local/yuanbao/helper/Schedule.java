package local.yuanbao.helper;

import android.app.*;
import android.content.*;
import android.os.Build;
import java.util.Calendar;

final class Schedule {
    static void set(Context c){
        AlarmManager alarm=c.getSystemService(AlarmManager.class);
        PendingIntent pi=PendingIntent.getBroadcast(c,3,new Intent(c,TaskReceiver.class).setAction(TaskReceiver.DAILY),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        alarm.cancel(pi);
        if(!State.prefs(c).getBoolean("auto",false))return;
        long when=Rules.next(Calendar.getInstance(),State.prefs(c).getInt("hour",9),State.prefs(c).getInt("minute",0));
        setAlarm(c,when,pi);State.prefs(c).edit().putLong("next",when).apply();
    }
    static void setAlarm(Context c,long when,PendingIntent pi){
        AlarmManager am=c.getSystemService(AlarmManager.class);
        try{
            if(Build.VERSION.SDK_INT<31||am.canScheduleExactAlarms())am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,when,pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,when,pi);
        }catch(SecurityException e){am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,when,pi);}
    }
    static void due(Context c){
        if(!State.prefs(c).getBoolean("auto",false))return;
        Schedule.set(c);
        if(State.day().equals(State.prefs(c).getString("auto_done",""))){State.publishReport(c,"今日定时任务已完成","跳过当天重复触发，以下是最近核验的任务状态。");return;}
        State.prefs(c).edit().putString("pending",State.day()).putBoolean("pending_check",false).apply();
        State.log(c,"每日定时已触发");resume(c);
    }
    static void resume(Context c){
        if(!State.prefs(c).getBoolean("auto",false))return;
        if(!State.day().equals(State.prefs(c).getString("pending","")))return;
        if(TaskService.current!=null&&State.unlocked(c))TaskService.current.startTasks(State.prefs(c).getBoolean("pending_check",false),true);
        else if(TaskService.current==null&&State.unlocked(c)&&AccessibilityKeeper.hasSecurePermission(c)){
            AccessibilityKeeper.tryAutoEnableAsync(c,()->{
                if(TaskService.current!=null&&State.unlocked(c)){
                    TaskService.current.startTasks(State.prefs(c).getBoolean("pending_check",false),true);
                }else{
                    State.publishReport(c,"今日任务待运行","无障碍服务自动恢复未成功，请在系统设置中开启后继续。");
                }
            });
        }
        else State.publishReport(c,"今日任务待运行",TaskService.current==null?"无障碍服务未连接，请在系统设置中恢复后继续。":"手机处于锁屏状态，解锁后补跑。");
    }
}

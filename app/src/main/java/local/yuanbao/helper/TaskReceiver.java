package local.yuanbao.helper;

import android.content.*;

public class TaskReceiver extends BroadcastReceiver {
    static final String DAILY="local.yuanbao.helper.DAILY",STOP="local.yuanbao.helper.STOP",TEST="local.yuanbao.helper.TEST";
    @Override public void onReceive(Context c,Intent intent){
        String action=intent.getAction();
        if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)){
            java.io.File apk=ApkFileProvider.updateApkFile(c);
            if(!new UpdateCache(apk).clear()){
                android.util.Log.w("YuanbaoHelper","更新已完成，但未能清理缓存安装包");
            }
        }
        if(STOP.equals(action)){
            State.prefs(c).edit().remove("pending").apply();
            if(TaskService.current!=null)TaskService.current.stopTasks();
        }else if(TEST.equals(action)){
            State.log(c,"测试定时已触发");
            if(TaskService.current!=null)TaskService.current.startTasks(true,true);
            else if(AccessibilityKeeper.hasSecurePermission(c)){
                AccessibilityKeeper.tryAutoEnableAsync(c,()->{
                    if(TaskService.current!=null)TaskService.current.startTasks(true,true);
                    else State.publishReport(c,"定时检查未启动","无障碍服务自动恢复未成功，请手动开启后重试。");
                });
            }
            else State.publishReport(c,"定时检查未启动","无障碍服务未连接，请恢复后重试。");
        }else if(DAILY.equals(action))Schedule.due(c);
        else {Schedule.set(c);Schedule.resume(c);}
    }
}

package local.yuanbao.helper;

import android.content.*;

public class TaskReceiver extends BroadcastReceiver {
    static final String DAILY="local.yuanbao.helper.DAILY",STOP="local.yuanbao.helper.STOP",TEST="local.yuanbao.helper.TEST";
    @Override public void onReceive(Context c,Intent intent){
        String action=intent.getAction();
        if(STOP.equals(action)){
            State.prefs(c).edit().remove("pending").apply();
            if(TaskService.current!=null)TaskService.current.stopTasks();
        }else if(TEST.equals(action)){
            State.log(c,"测试定时已触发");
            if(TaskService.current!=null)TaskService.current.startTasks(true,true);
            else State.publishReport(c,"定时检查未启动","无障碍服务未连接，请恢复后重试。");
        }else if(DAILY.equals(action))Schedule.due(c);
        else {Schedule.set(c);Schedule.resume(c);}
    }
}

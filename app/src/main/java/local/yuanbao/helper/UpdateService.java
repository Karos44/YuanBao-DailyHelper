package local.yuanbao.helper;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.File;
import java.util.*;

/** Owns the download independently of the activity and its update dialog. */
public final class UpdateService extends Service {
    static final String OPEN="local.yuanbao.helper.UPDATE_PROGRESS";
    static final String CHANNEL="apk_downloads";
    static final int NOTICE=81;
    static volatile Job current;
    static final class Job {
        final Updater.ReleaseInfo release;
        volatile Updater.ReleaseInfo previous;
        final UpdateTransfer transfer;
        volatile String detail="正在准备线路",progress="";
        volatile int percent=-1;
        volatile boolean finished;
        String error;
        long lastRender;
        Job(Updater.ReleaseInfo release){
            this.release=release;
            transfer=new UpdateTransfer(release.size,release.sha,this::render);
        }
        void render(String route,long bytes,long speed){
            long t=UpdateTransfer.now();
            if(t-lastRender<250 && route.equals(detail) && bytes!=release.size)return;
            lastRender=t;
            detail=route;
            percent=bytes==0?-1:(int)(100*bytes/release.size);
            progress=bytes==0 || bytes==release.size?"":String.format(Locale.ROOT,"%d%%（%.2f / %.2f MB） · %s",Math.max(0,percent),
                bytes/1048576d,release.size/1048576d,speed==0?"测速中":speed>=1048576?
                String.format(Locale.ROOT,"%.1f MB/s",speed/1048576d):String.format(Locale.ROOT,"%.1f KB/s",speed/1024d));
        }
    }
    static Job running(){
        Job job=current;
        return job!=null && !job.finished?job:null;
    }

    static Job start(Context c,Updater.ReleaseInfo info,Updater.ReleaseInfo previous){
        if(current!=null && !current.finished)return current;
        Job job=new Job(info);
        job.previous=previous;
        current=job;
        try{c.startForegroundService(new Intent(c,UpdateService.class));}
        catch(RuntimeException e){
            job.error="无法启动下载，请在助手前台重试";
            job.finished=true;
        }
        return job;
    }

    private final Handler main=new Handler(Looper.getMainLooper());
    private Job active;
    private NotificationManager manager;
    private Notification notification(Job job){
        Intent open=new Intent(this,MainActivity.class).setAction(OPEN)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending=PendingIntent.getActivity(this,NOTICE,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        String title="元宝助手 "+job.release.tag;
        String text=job.detail+"\n"+job.progress;
        if(job.finished){
            title+=job.error==null?" 下载完成":" 下载失败";
            text=job.error==null?"校验通过，点此查看并安装":job.error+"，点此查看";
        }else if(job.percent>=0)title+=" · "+job.percent+"%";
        Notification.Builder b=new Notification.Builder(this,CHANNEL)
            .setContentTitle(title).setContentText(text.replace('\n',' '))
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setSmallIcon(R.drawable.ic_daily_logo).setContentIntent(pending)
            .setOnlyAlertOnce(true).setAutoCancel(job.finished).setOngoing(!job.finished);
        if(!job.finished)b.setProgress(100,Math.max(0,job.percent),job.percent<0);
        if(Build.VERSION.SDK_INT>=31)b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(active==null || active.finished)return;
            manager.notify(NOTICE,notification(active));
            main.postDelayed(this,900);
        }
    };
    @Override public int onStartCommand(Intent intent,int flags,int id){
        Job job=current;
        if(job==null || job.finished){stopSelf(id);return START_NOT_STICKY;}
        if(active==job)return START_NOT_STICKY;
        active=job;
        manager=getSystemService(NotificationManager.class);
        NotificationChannel channel=new NotificationChannel(CHANNEL,"应用更新",NotificationManager.IMPORTANCE_DEFAULT);
        channel.setSound(null,null);channel.enableVibration(false);
        manager.createNotificationChannel(channel);
        startForeground(NOTICE,notification(job));
        main.postDelayed(tick,500);
        new Thread(()->download(job),"update-download").start();
        return START_NOT_STICKY;
    }
    private void download(Job job){
        Updater.ReleaseInfo info=job.release;
        File apk=ApkFileProvider.updateApkFile(this);
        try{
            List<UpdateTransfer.Route> routes=new ArrayList<>();
            routes.add(new UpdateTransfer.Route("GitHub 直连",info.apkUrl));
            if(info.assetId>0)routes.add(new UpdateTransfer.Route("GitHub 接口",
                "https://api.github.com/repos/"+Updater.REPO+"/releases/assets/"+info.assetId));
            routes.add(new UpdateTransfer.Route("加速镜像 gh-proxy.com","https://gh-proxy.com/"+info.apkUrl));
            job.transfer.trace=message->android.util.Log.i("YuanbaoUpdate",message);
            UpdateCache cache=new UpdateCache(apk);
            synchronized(UpdateCache.class){
                cache.prepare(info);
            }
            job.transfer.run(apk,routes);
            // A .next record also allows recovery if the process dies after the APK rename.
            try{cache.promote();}
            catch(java.io.IOException pending){android.util.Log.w("YuanbaoUpdate","安装包记录将在下次检查时恢复");}
        }catch(Exception e){
            job.error=e.getMessage()==null?"下载失败":e.getMessage();
        }finally{
            new File(apk.getPath()+".part").delete();
            main.post(()->{
                if(active!=job)return;
                main.removeCallbacks(tick);
                if(job.transfer.cancelled)job.error="已取消下载";
                job.finished=true;
                stopForeground(STOP_FOREGROUND_REMOVE);
                if(!job.transfer.cancelled)manager.notify(NOTICE,notification(job));
                else current=null;
                active=null;
                stopSelf();
            });
        }
    }
    @Override public void onDestroy(){
        main.removeCallbacks(tick);
        if(active!=null){active.transfer.cancel();active.error="下载已中断";active.finished=true;active=null;}
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}

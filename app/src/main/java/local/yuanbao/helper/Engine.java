package local.yuanbao.helper;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.*;

final class Engine {
    static final String TARGET="com.tencent.hunyuan.app.chat";
    static final String FUN="点击查看趣味内容";

    static class Locked extends Exception{}
    static class Summary { int completed,skipped,failed; }
    static class TaskInfo {
        boolean present;
        int done=-1,total=-1;
        boolean hasProgress(){return done>=0&&total>0;}
        boolean isDone(){return hasProgress()&&done>=total;}
    }

    private final TaskService service;
    private final long deadline=System.currentTimeMillis()+14*60*1000L;
    private String lastTemplateTitle="";
    private boolean awaitingExternalAuth=false;
    private long lastBringForwardMs=0;
    private String lastOverlayKey="";
    private int overlayStreak=0;
    private String mutedOverlayKey="";
    private long overlayMutedUntil=0;

    Engine(TaskService s){service=s;}

    void check()throws Exception{
        if(service.cancelled)throw new IllegalStateException("已停止运行");
        if(!State.unlocked(service))throw new Locked();
        if(System.currentTimeMillis()>deadline)throw new IllegalStateException("运行时间超限，已停止");
    }

    void sleep(long ms)throws Exception{
        for(long end=System.currentTimeMillis()+ms;System.currentTimeMillis()<end;){
            check();
            Thread.sleep(Math.min(150,Math.max(1,end-System.currentTimeMillis())));
        }
    }

    Ui read()throws Exception{check();return Ui.read(service);}

    DisplayMetrics metrics(){
        DisplayMetrics dm=new DisplayMetrics();
        service.getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(dm);
        return dm;
    }

    int statusBarHeight(){
        int id=service.getResources().getIdentifier("status_bar_height","dimen","android");
        return id>0?service.getResources().getDimensionPixelSize(id):Math.round(28f*metrics().density);
    }

    boolean dismissOverlays()throws Exception{
        Ui u=read();
        if(u!=null){
            Ui.Node close=u.findRewardCloseButton();
            if(close!=null){
                String key=close.brief();
                if(!key.equals(mutedOverlayKey)||System.currentTimeMillis()>=overlayMutedUntil){
                    overlayStreak=key.equals(lastOverlayKey)?overlayStreak+1:1;
                    lastOverlayKey=key;
                    if(overlayStreak==1){
                        State.log(service,"弹窗自愈：识别到奖励/提示关闭按钮（"+key+"），点击关闭");
                        tapNode(close,.5f,false);
                    }else if(overlayStreak==2){
                        State.log(service,"弹窗自愈：首次关闭未生效（"+key+"），改用无障碍点击");
                        if(!tapNative(close))tapGesture(close);
                    }else if(overlayStreak==3){
                        State.log(service,"弹窗自愈：关闭按钮无响应（"+key+"），改用返回键关闭");
                        pressBack();
                    }else{
                        State.log(service,"弹窗自愈：目标持续未消失（"+key+"），暂跳过该控件 25 秒以防死循环");
                        mutedOverlayKey=key;
                        overlayMutedUntil=System.currentTimeMillis()+25_000L;
                        overlayStreak=0;
                        lastOverlayKey="";
                        return false;
                    }
                    service.clearRewardCache();
                    sleep(600);
                    return true;
                }
            }else{
                overlayStreak=0;
                lastOverlayKey="";
            }
        }
        if(service.rewardVisible()){
            overlayStreak=0;
            lastOverlayKey="";
            check();
            if(read()==null)return false;
            DisplayMetrics dm=metrics();
            State.log(service,"弹窗自愈：识别到积分奖励弹窗，点击关闭叉号");
            service.gesture(dm.widthPixels*.5f,dm.heightPixels*(1252f/1600),dm.widthPixels*.5f,dm.heightPixels*(1252f/1600),70);
            service.clearRewardCache();
            sleep(900);
            return true;
        }
        if(u!=null&&u.hasRewardPopupText()){
            overlayStreak=0;
            lastOverlayKey="";
            State.log(service,"弹窗自愈：通用返回键关闭积分提示窗");
            pressBack();
            service.clearRewardCache();
            return true;
        }
        overlayStreak=0;
        lastOverlayKey="";
        return false;
    }

    Ui waitPage(long timeout)throws Exception{
        long end=System.currentTimeMillis()+timeout;
        long nullSince=0;
        do{
            if(dismissOverlays()){nullSince=0;continue;}
            Ui u=read();
            if(u!=null){
                nullSince=0;
                if(!u.loading())return u;
            }else if(!awaitingExternalAuth){
                long now=System.currentTimeMillis();
                if(nullSince==0)nullSince=now;
                if(now-nullSince>=5000&&now-lastBringForwardMs>=5500){
                    lastBringForwardMs=now;
                    nullSince=now;
                    State.log(service,"全局自愈：已离开元宝超过 5 秒，自动拉回元宝前台");
                    service.bringYuanbaoForward();
                    sleep(1600);
                    continue;
                }
            }
            sleep(400);
        }while(System.currentTimeMillis()<end);
        return read();
    }

    /** Safely backs out of any stuck sub-page or external app back to Yuanbao home / welfare center. */
    void recoverToHome()throws Exception{
        State.log(service,"异常自救：尝试退出当前卡住页面并返回元宝主页");
        for(int i=0;i<7;i++){
            check();
            if(dismissOverlays())continue;
            Ui u=read();
            if(u==null){
                service.bringYuanbaoForward();
                lastBringForwardMs=System.currentTimeMillis();
                sleep(1800);
                continue;
            }
            if(u.chatReady()||u.welfare()){
                if(u.chatReady())dismissChatKeyboard(u);
                return;
            }
            pressBack();
        }
    }

    void tap(Ui.Node n)throws Exception{tapNode(n,.5f,true);}
    void tap(Ui.Node n,float y)throws Exception{tapNode(n,y,true);}
    boolean tapNative(Ui.Node n)throws Exception{
        if(n==null)return false;
        final Ui.Node target=n;
        Boolean clicked=service.onMain(()->{
            AccessibilityNodeInfo root=Ui.targetRoot(service);
            if(root==null)return false;
            try{return Ui.nativeClick(root,target);}finally{root.recycle();}
        });
        if(Boolean.TRUE.equals(clicked)){sleep(750);return true;}
        return false;
    }

    /** Direct touch-gesture tap for WebView buttons whose parent swallows Accessibility ACTION_CLICK. */
    void tapGesture(Ui.Node n)throws Exception{
        if(n==null||!n.shown())throw new IllegalStateException("目标按钮不可见");
        check();
        Ui latest=waitPage(4000);
        if(latest!=null){
            Ui.Node updated=latest.current(n);
            if(updated!=null)n=updated;
        }
        DisplayMetrics dm=metrics();
        if(!n.onScreen(dm.widthPixels,dm.heightPixels)&&tapNative(n))return;
        service.gesture(n.rect.exactCenterX(),n.rect.exactCenterY(),n.rect.exactCenterX(),n.rect.exactCenterY(),70);
        sleep(800);
    }

    void tapNode(Ui.Node n,float y,boolean refresh)throws Exception{
        if(n==null||!n.shown())throw new IllegalStateException("目标按钮不可见");
        check();
        if(refresh){
            Ui latest=waitPage(5000);
            if(latest!=null){
                Ui.Node updated=latest.current(n);
                if(updated!=null)n=updated;
            }
        }
        DisplayMetrics dm=metrics();
        float tx=n.rect.exactCenterX();
        float ty=n.rect.top+n.rect.height()*y;
        boolean inScreen=tx>2&&tx<dm.widthPixels-2&&ty>2&&ty<dm.heightPixels-2;
        boolean isEditor="android.widget.EditText".equals(n.cls);
        // Prefer real finger touch gesture for maximum WebView & Compose compatibility across all OEMs.
        if(inScreen&&!isEditor){
            if(service.tryGesture(tx,ty,tx,ty,65)){sleep(750);return;}
        }
        // Fallback to native accessibility click (or primary path for EditText focus).
        if(tapNative(n))return;
        if(inScreen){
            service.gesture(tx,ty,tx,ty,70);
            sleep(750);
        }
    }

    Ui.Node find(String value,boolean desc,long timeout,int scroll)throws Exception{
        long end=System.currentTimeMillis()+timeout;
        do{
            Ui u=waitPage(5000);
            if(u!=null){
                Ui.Node n=u.find(value,desc);
                if(n!=null)return n;
                if(scroll-->0){swipeUp();continue;}
            }
            sleep(450);
        }while(System.currentTimeMillis()<end);
        return null;
    }

    Ui.Node findEither(String value,long timeout,int scroll)throws Exception{
        long end=System.currentTimeMillis()+timeout;
        do{
            Ui u=waitPage(5000);
            if(u!=null){
                Ui.Node n=u.either(value);
                if(n!=null)return n;
                if(scroll-->0){swipeUp();continue;}
            }
            sleep(450);
        }while(System.currentTimeMillis()<end);
        return null;
    }

    Ui.Node findOrThrow(String value,boolean desc,long timeout,int scroll)throws Exception{
        Ui.Node n=find(value,desc,timeout,scroll);
        if(n==null){
            Ui cur=read();
            State.log(service,"未找到「"+value+"」，当前界面："+(cur!=null?cur.describe():"无"));
            throw new IllegalStateException("未找到按钮："+value);
        }
        return n;
    }

    Ui.Node findOrThrowEither(String value,long timeout,int scroll)throws Exception{
        Ui.Node n=findEither(value,timeout,scroll);
        if(n==null){
            Ui cur=read();
            State.log(service,"未找到「"+value+"」，当前界面："+(cur!=null?cur.describe():"无"));
            throw new IllegalStateException("未找到按钮："+value);
        }
        return n;
    }

    Ui.Node findChatSendButton(long timeout)throws Exception{
        DisplayMetrics dm=metrics();
        long end=System.currentTimeMillis()+timeout;
        do{
            Ui u=waitPage(5000);
            if(u!=null){
                Ui.Node btn=u.findChatSendButton(dm.widthPixels,dm.heightPixels);
                if(btn!=null)return btn;
            }
            sleep(450);
        }while(System.currentTimeMillis()<end);
        Ui cur=read();
        State.log(service,"未找到发送按钮，当前界面："+(cur!=null?cur.describe():"无"));
        throw new IllegalStateException("未找到按钮：发送消息");
    }

    void swipeUp()throws Exception{
        DisplayMetrics dm=metrics();check();
        service.gesture(dm.widthPixels*.49f,dm.heightPixels*.78f,dm.widthPixels*.49f,dm.heightPixels*.32f,420);
        sleep(550);
    }

    void swipeDown()throws Exception{
        DisplayMetrics dm=metrics();check();
        service.gesture(dm.widthPixels*.49f,dm.heightPixels*.30f,dm.widthPixels*.49f,dm.heightPixels*.82f,380);
        sleep(550);
    }

    void pressBack()throws Exception{
        check();
        Ui before=read();
        String beforeSig=before!=null?before.stableDescribe():"";
        service.onMain(()->service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK));
        service.lastActivity="";
        sleep(850);
        // Universal OEM fallback: if system BACK was swallowed on a sub-page, tap top-left back button.
        if(!beforeSig.isEmpty()&&before!=null&&!before.chatReady()&&!before.drawerOpen()){
            Ui after=read();
            if(after!=null&&!after.chatReady()&&beforeSig.equals(after.stableDescribe())){
                DisplayMetrics dm=metrics();
                Ui.Node backBtn=null;
                String[] backLabels=after.accountSettingsPage()
                    ?new String[]{"退出设置页面","返回","返回上一页","关闭","抽屉页入口"}
                    :new String[]{"退出设置页面","返回","返回上一页","关闭"};
                for(String lbl:backLabels){
                    backBtn=after.either(lbl);
                    if(backBtn!=null)break;
                }
                if(backBtn==null){
                    int maxTop=(int)(dm.heightPixels*0.18f);
                    int maxLeft=(int)(dm.widthPixels*0.24f);
                    for(Ui.Node n:after.nodes){
                        if(n.shown()&&n.clickable&&n.rect.top<maxTop&&n.rect.left<maxLeft&&n.rect.width()<dm.widthPixels*0.25f){
                            backBtn=n;break;
                        }
                    }
                }
                if(backBtn!=null){
                    tapGesture(backBtn);
                }else{
                    service.gesture(dm.widthPixels*0.10f,statusBarHeight()+dm.density*28f,dm.widthPixels*0.10f,statusBarHeight()+dm.density*28f,70);
                    sleep(750);
                }
            }
        }
    }

    boolean dismissChatKeyboard(Ui page)throws Exception{
        Ui.Node editor=page.inputEditor();
        if(editor==null||!editor.focused)return false;
        boolean visible=service.onMain(()->{
            for(android.view.accessibility.AccessibilityWindowInfo window:service.getWindows()){
                if(window.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD)return true;
            }
            return false;
        });
        if(visible){
            State.log(service,"返回福利中心：收起输入法");
            pressBack();
        }
        return visible;
    }

    Ui center(boolean forceReenter)throws Exception{
        boolean keyboardDismissed=false;
        int nullCount=0,pillTries=0,reenterDone=0,stuckCount=0,drawerClickTries=0;
        String lastPage="";
        for(int i=0;i<26;i++){
            check();
            if(dismissOverlays())continue;
            Ui u=read();
            if(u==null){
                nullCount++;
                if(nullCount==4||nullCount==9){
                    State.log(service,"页面恢复：元宝未在前台，重新拉起元宝");
                    service.bringYuanbaoForward();
                    sleep(2500);
                }else sleep(600);
                continue;
            }
            nullCount=0;
            if(u.loading()){sleep(500);continue;}
            if(u.welfare()){
                if(forceReenter&&reenterDone==0){
                    reenterDone++;
                    State.log(service,"刷新福利中心：先退回再重进以刷新进度");
                    pressBack();
                    continue;
                }
                return u;
            }
            if(u.chatReady()){
                if(!keyboardDismissed&&dismissChatKeyboard(u)){keyboardDismissed=true;continue;}
                learningDrafts.remember(u);
            }
            String page=u.describe();
            if(!page.equals(lastPage)){
                State.log(service,"前往福利中心："+page);
                lastPage=page;stuckCount=0;
            }else stuckCount++;

            if(!awaitingExternalAuth&&(u.loginPage()||u.visitorHome())){
                throw new IllegalStateException("元宝未登录或登录已失效，请先在元宝内完成登录");
            }
            if(u.contains("确认放弃当前对话")&&u.either("确认")!=null){
                tap(u.either("确认"));continue;
            }
            if(u.contains("继续登录")&&u.either("坚持退出")!=null){
                tap(u.either("坚持退出"));continue;
            }
            if(u.minePage()){
                State.log(service,"页面恢复：退出「我的」页面");
                pressBack();continue;
            }
            if(u.mallPage()||u.orderDetailPage()){
                State.log(service,"页面恢复：退出兑换商城/订单页，返回福利中心");
                pressBack();continue;
            }
            if(u.settingsPage()||u.accountSettingsPage()){
                State.log(service,"页面恢复：退出设置页，返回侧边栏");
                leaveSettings();continue;
            }
            if(!u.chatReady()&&(u.camera()||u.contains("一次框选一道题")||u.photoEditor()||u.has("智能P图")||service.lastActivity.endsWith("CameraCaptureActivity"))){
                State.log(service,"页面恢复：退出拍题/P图子页");
                pressBack();continue;
            }
            if(u.contains("新版本")&&u.contains("立即更新")){
                State.log(service,"弹窗自愈：关闭版本更新提示");
                pressBack();continue;
            }
            if(u.has("快速")&&u.has("深度")&&u.has("专家")){
                pressBack();continue;
            }
            if(u.drawerOpen()){
                DisplayMetrics dm=metrics();
                Ui.Node entry=u.findSidebarWelfareEntry(dm.widthPixels,dm.heightPixels);
                if(entry!=null){
                    drawerClickTries++;
                    if(drawerClickTries==1){
                        State.log(service,"进入福利中心：点击侧边栏入口");
                        tap(entry);sleep(800);continue;
                    }else if(drawerClickTries==2){
                        State.log(service,"进入福利中心：侧边栏入口未跳转（"+entry.brief()+"），改用无障碍点击");
                        if(!tapNative(entry))tapGesture(entry);
                        sleep(800);continue;
                    }else{
                        State.log(service,"页面恢复：侧边栏入口多次点击无响应（"+entry.brief()+"），关闭侧边栏重试");
                        drawerClickTries=0;
                        pressBack();sleep(600);continue;
                    }
                }
            }else{
                drawerClickTries=0;
            }
            Ui.Node drawer=u.either("抽屉页入口");
            if(drawer!=null){
                DisplayMetrics dm=metrics();
                Ui.Node pill=u.findWelfarePill(dm.heightPixels);
                if(pill!=null&&pillTries<2){
                    pillTries++;
                    State.log(service,"进入福利中心：点击主页入口");
                    tap(pill);sleep(800);continue;
                }
                if(stuckCount>=2){
                    State.log(service,"页面恢复：侧边栏无响应，返回上一页重试");
                    pressBack();stuckCount=0;continue;
                }
                State.log(service,"进入福利中心：打开侧边栏");
                tap(drawer);sleep(600);continue;
            }
            Ui.Node backWelfare=u.either("返回福利中心");
            if(backWelfare!=null){
                State.log(service,"进入福利中心：点击返回福利中心");
                tap(backWelfare);sleep(800);continue;
            }
            if(stuckCount>=5){
                throw new IllegalStateException("页面持续无变化，已自动中止（停留在："+lastPage+"）");
            }
            if(stuckCount>=1&&!u.chatReady()&&!u.drawerOpen()){
                State.log(service,"页面恢复：按返回键回到主界面");
                pressBack();continue;
            }
            sleep(600);
        }
        throw new IllegalStateException("多次自救后仍未能进入福利中心；当前页面："+lastPage);
    }

    void scrollWelfareToTop()throws Exception{
        String prev="";
        for(int i=0;i<4;i++){
            Ui u=waitPage(4000);
            if(u!=null&&u.atWelfareTop())return;
            String d=u!=null?u.stableDescribe():"";
            if(i>0&&!d.isEmpty()&&d.equals(prev))return;
            prev=d;
            swipeDown();
        }
    }

    Map<String,TaskInfo> scanWelfare()throws Exception{
        Map<String,TaskInfo> map=new LinkedHashMap<>();
        for(String id:Rules.IDS)map.put(id,new TaskInfo());
        // Wait briefly for WebView task cards to hydrate before scanning.
        long readyEnd=System.currentTimeMillis()+6000;
        while(System.currentTimeMillis()<readyEnd){
            Ui u=waitPage(3000);
            if(u!=null&&(u.hasTaskMarker("daily")||u.hasTaskMarker("same_template")||u.hasTaskMarker("fun")||u.hasTaskMarker("writing")))break;
            sleep(450);
        }
        scrollWelfareToTop();
        String prevDesc="";
        for(int step=0;step<5;step++){
            Ui u=waitPage(5000);
            if(u==null)break;
            if(step==0){
                State.log(service,"首屏控件："+u.describe());
                int pts=u.readPoints(metrics().heightPixels);
                if(pts>=0)State.setLastPoints(service,pts);
            }
            int foundAll=0;
            for(String id:Rules.IDS){
                TaskInfo info=map.get(id);
                if(u.hasTaskMarker(id))info.present=true;
                int[] p=u.progressForId(id);
                if(p!=null){info.present=true;info.done=p[0];info.total=p[1];}
                if(info.hasProgress())foundAll++;
            }
            if(foundAll==Rules.IDS.length){
                State.log(service,"扫描完成：全部 "+Rules.IDS.length+" 项技能进度已就绪");
                break;
            }
            String desc=u.stableDescribe();
            if(step>0&&desc.equals(prevDesc))break;
            prevDesc=desc;
            swipeUp();
        }
        return map;
    }

    int[] locateProgress(String id)throws Exception{
        for(int round=0;round<2;round++){
            Ui u=center(round==1);
            int[] p=u.progressForId(id);
            if(p!=null)return p;
            scrollWelfareToTop();
            String prev="";
            for(int s=0;s<5;s++){
                u=waitPage(4000);
                if(u==null)break;
                p=u.progressForId(id);
                if(p!=null)return p;
                String d=u.stableDescribe();
                if(s>0&&d.equals(prev))break;
                prev=d;
                swipeUp();
            }
        }
        return null;
    }

    private Ui.LearningDrafts learningDrafts=new Ui.LearningDrafts();

    void waitChat()throws Exception{waitChat(null);}

    void waitChat(Ui.LearningTurn learning)throws Exception{
        long end=System.currentTimeMillis()+120000;
        long started=System.currentTimeMillis();
        int nullStreak=0;
        do{
            Ui u=waitPage(6000);
            if(u!=null){
                nullStreak=0;
                boolean welfare=u.welfare();
                // A stale WebView frame after a card tap is not a return from chat.
                if(learning!=null && learning.awaitingExit(welfare,System.currentTimeMillis()-started)){
                    sleep(200);
                    continue;
                }
                if(welfare)return;
                if(learning!=null && sendLearningDraft(learning,u))continue;
                if(u.chatReady()&&!u.generating()){
                    sleep(1400);
                    Ui next=waitPage(5000);
                    if(learning!=null && sendLearningDraft(learning,next))continue;
                    if(next!=null&&(next.welfare()||(next.chatReady()&&!next.generating())))return;
                }
            }else{
                if(learning!=null)learning.closed=true;
                nullStreak++;
                if(nullStreak==2||nullStreak==4){
                    State.log(service,"等待生成自救：元宝不在前台，重新拉起元宝");
                    service.bringYuanbaoForward();
                    sleep(1800);
                }else if(nullStreak>=6){
                    State.log(service,"等待生成自救：前台持续无元宝窗口，提前返回核对进度");
                    return;
                }
            }
            sleep(600);
        }while(System.currentTimeMillis()<end);
        State.log(service,"等待生成已达上限（"+((System.currentTimeMillis()-started)/1000)+"s），直接返回福利中心核对进度");
    }

    void input(String value)throws Exception{
        Ui page=read();
        for(int attempt=0;attempt<2;attempt++){
            check();
            Ui.Node editor=page==null?null:page.inputEditor();
            if(editor!=null){
                if(page.inputMatches(value))return;
                boolean accepted=service.onMain(()->{
                    AccessibilityNodeInfo root=Ui.targetRoot(service);
                    if(root==null)return false;
                    try{
                        return TARGET.equals(Ui.value(root.getPackageName()))&&setText(root,editor,value);
                    }finally{root.recycle();}
                });
                sleep(500);
                page=waitPage(4000);
                if(page!=null&&page.inputMatches(value))return;
                State.log(service,"输入框未回显：焦点="+editor.focused+"，系统接受写入="+accepted);
            }
            if(attempt==0){
                Ui.Node retry=page==null?null:page.inputEditor();
                if(retry!=null)tapGesture(retry);
                page=waitPage(4000);
            }
        }
        throw new IllegalStateException("输入框写入失败");
    }

    boolean setText(AccessibilityNodeInfo n,Ui.Node target,String text){
        if(n.isVisibleToUser()&&n.isEnabled()&&!n.isPassword()&&"android.widget.EditText".equals(Ui.value(n.getClassName()))){
            Rect bounds=new Rect();
            n.getBoundsInScreen(bounds);
            if(bounds.equals(target.rect)&&(!target.focused||n.isFocused())){
                Bundle args=new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text);
                return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args);
            }
        }
        for(int i=0;i<n.getChildCount();i++){
            AccessibilityNodeInfo c=n.getChild(i);
            if(c!=null){try{if(setText(c,target,text))return true;}finally{c.recycle();}}
        }
        return false;
    }

    void status(String id,String value){
        String acct=Accounts.activeId(service);
        State.saveTaskValue(service,acct,id,value);
        String prefix=acct.isEmpty()?"":"["+Accounts.providerLabel(acct)+"] ";
        State.log(service,prefix+value);
    }

    Summary run(boolean checkOnly)throws Exception{
        Summary first=runSingleAccount(checkOnly,"");
        if(!checkOnly&&Accounts.isDualSwitchEnabled(service)){
            String firstId=Accounts.activeId(service);
            if(!firstId.isEmpty()){
                String secondId=Accounts.otherId(firstId);
                if(Accounts.get(service,secondId)!=null){
                    State.log(service,"── 自动切换账号："+Accounts.providerLabel(firstId)+" → "+Accounts.providerLabel(secondId)+" ──");
                    boolean switched=switchToAccount(secondId);
                    if(switched){
                        State.clearTodayTasksFor(service,secondId);
                        Summary second=runSingleAccount(false,secondId);
                        first.completed+=second.completed;
                        first.skipped+=second.skipped;
                        first.failed+=second.failed;
                    }else{
                        State.log(service,"自动切换至 "+Accounts.providerLabel(secondId)+" 未完成，已跳过第二账号");
                    }
                }
            }
        }
        return first;
    }

    Summary runSingleAccount(boolean checkOnly,String hintProvider)throws Exception{
        Summary summary=new Summary();
        // Cold launch wait with one relaunch fallback.
        Ui init=waitPage(12000);
        if(init==null){
            State.log(service,"冷启动等待：重新拉起元宝");
            service.bringYuanbaoForward();
            init=waitPage(18000);
        }
        if(init==null)throw new IllegalStateException("未读到元宝页面，请确认元宝已登录且未被系统拦截");
        if(init.loginPage()||init.visitorHome()){
            throw new IllegalStateException("元宝未登录或登录已失效，请先在元宝内完成登录");
        }

        learningDrafts=new Ui.LearningDrafts();
        if(init.chatReady())learningDrafts.remember(init);

        // Fast passive account sync: match greeting nickname on current page, or sidebar nickname when 2 slots exist.
        if(hintProvider!=null&&!hintProvider.isEmpty()){
            Accounts.setActiveId(service,hintProvider);
        }else{
            String fastNick=init.homeGreetingNickname();
            String matched=!fastNick.isEmpty()?Accounts.findSlotByNickname(service,fastNick):"";
            if(!matched.isEmpty()){
                Accounts.setActiveId(service,matched);
            }else if(Accounts.slotIds(service).size()>=2){
                Ui drawer=init.drawerOpen()?init:openSidebar();
                if(drawer!=null){
                    String sNick=drawer.findSidebarNickname(drawer.findSidebarAvatar(metrics().heightPixels));
                    String sMatch=!sNick.isEmpty()?Accounts.findSlotByNickname(service,sNick):"";
                    if(!sMatch.isEmpty())Accounts.setActiveId(service,sMatch);
                }
            }
        }

        center(false);
        String acct=Accounts.activeId(service);
        String tag=acct.isEmpty()?"":"["+Accounts.providerLabel(acct)+"] ";
        State.log(service,tag+"正在扫描今日福利中心任务列表…");
        Map<String,TaskInfo> scanned=scanWelfare();

        int activeCount=0,doneCount=0;
        for(int index=0;index<Rules.IDS.length;index++){
            check();
            String id=Rules.IDS[index];
            String name=Rules.NAMES[index];
            if(!State.prefs(service).getBoolean("selected_"+id,true))continue;

            TaskInfo info=scanned.get(id);
            if(info==null||!info.present){
                status(id,name+"：今日无此任务（已跳过）");
                summary.skipped++;
                continue;
            }
            activeCount++;
            if(checkOnly){
                String v=info.isDone()?"已完成":(info.hasProgress()?format(info.done,info.total):"尚未完成");
                status(id,name+"："+v);
                if(info.isDone()){summary.completed++;doneCount++;}
                continue;
            }
            if(info.isDone()){
                status(id,name+"：已完成");
                summary.completed++;
                doneCount++;
                continue;
            }

            State.log(service,tag+"匹配到技能并开始执行："+name);
            boolean taskFinished=false;
            String lastErrMsg="";
            for(int retry=0;retry<2;retry++){
                if(retry==1){
                    State.log(service,tag+name+" 首次遇阻，已回主页恢复并自动重试（第 2 次）");
                    try{recoverToHome();center(false);}catch(Exception ignored){}
                }
                try{
                    boolean ok="daily".equals(id)?runDaily():runCounted(id,info);
                    if(ok){
                        status(id,name+"：已完成");
                        summary.completed++;
                        doneCount++;
                        taskFinished=true;
                        break;
                    }
                    lastErrMsg="本轮未完全完成";
                }catch(Locked e){
                    throw e;
                }catch(Exception e){
                    if(service.cancelled)throw e;
                    lastErrMsg=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();
                    State.log(service,tag+name+" 遇到异常（第"+(retry+1)+"次）："+lastErrMsg);
                }
            }
            if(!taskFinished){
                int[] latest=null;
                try{recoverToHome();latest=locateProgress(id);}catch(Exception ignored){}
                if(latest!=null&&latest[0]>=latest[1]){
                    status(id,name+"：已完成");
                    summary.completed++;
                    doneCount++;
                }else{
                    String detail=latest!=null?format(latest[0],latest[1])+"（"+lastErrMsg+"）":lastErrMsg;
                    status(id,name+"：未完成（"+detail+"）");
                    summary.failed++;
                }
            }
        }
        if(!acct.isEmpty()){
            Accounts.updateTaskSummary(service,acct,doneCount,activeCount);
        }
        if(State.isAutoRedeemEnabled(service)){
            try{
                if(checkOnly)checkMallStatus();
                else runAutoRedeem();
            }catch(Locked e){
                throw e;
            }catch(Exception e){
                if(service.cancelled)throw e;
                String msg=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();
                State.log(service,tag+(checkOnly?"商城状态检查异常：":"积分兑换异常，已安全跳过：")+msg);
                State.setLastRedeemSummary(service,(checkOnly?"查询异常：":"兑换异常：")+msg);
            }
        }
        return summary;
    }

    String format(int done,int total){return done+"/"+total;}

    boolean waitDailyChat(long timeoutMs)throws Exception{
        long end=System.currentTimeMillis()+timeoutMs;
        while(System.currentTimeMillis()<end){
            Ui cur=waitPage(2000);
            if(cur!=null && cur.dailyChatComposer()!=null)return true;
            sleep(350);
        }
        return false;
    }

    boolean openDailyChat(Ui page)throws Exception{
        for(int step=0;step<3;step++){
            if(page==null)return false;
            if(page.dailyChatComposer()!=null)return step>0;
            DisplayMetrics dm=metrics();
            Ui.Node ask=page.findDailyAskButton(dm.widthPixels,dm.heightPixels);
            if(ask==null && step==0){
                Ui.Node hint=page.findDailyAskButton();
                if(hint==null)return false;
                if(hint.rect.bottom>dm.heightPixels*.94f)swipeUp();
                else if(hint.rect.top<dm.heightPixels*.08f)swipeDown();
                else return false;
                page=waitPage(3000);
                if(page==null)return false;
                dm=metrics();
                ask=page.findDailyAskButton(dm.widthPixels,dm.heightPixels);
            }
            if(ask==null)return false;
            check();
            if(step==1){
                State.log(service,"每日提问：未进入聊天页，改用无障碍点击（"+ask.brief()+"）");
                if(tapNative(ask) && waitDailyChat(3500))return true;
            }else{
                float x=step==2 && ask.rect.width()>dm.widthPixels*.5f
                    ?ask.rect.left+ask.rect.width()*.85f:ask.rect.exactCenterX();
                float y=ask.rect.exactCenterY();
                if(x<=2 || x>=dm.widthPixels-2 || y<=2 || y>=dm.heightPixels-2)return false;
                service.gesture(x,y,x,y,step==0?70:110);
                sleep(800);
                if(waitDailyChat(step==0?5000:4000))return true;
            }
            // A failed click can move the page. Never reuse coordinates from the previous frame.
            if(step<2)page=waitPage(3000);
        }
        return false;
    }

    boolean runDaily()throws Exception{
        for(int attempt=0;attempt<2;attempt++){
            center(attempt>0);
            scrollWelfareToTop();
            Ui u=waitPage(5000);
            if(u!=null&&u.dailyCompleted())return true;
            if(!openDailyChat(u)){
                Ui latest=read();
                if(latest!=null && latest.dailyCompleted())return true;
                State.log(service,"每日提问：未找到可点的去提问按钮或未进入聊天页");
                if(attempt==1)throw new IllegalStateException("去提问未进入可输入的聊天页");
                continue;
            }
            waitChat();
            Ui chat=read();
            Ui.Node inputBox=chat==null?null:chat.dailyChatComposer();
            if(inputBox==null || chat.generating())continue;
            tapNode(inputBox,.5f,false);
            Ui focused=read();
            if(focused==null || focused.dailyChatComposer()==null || focused.generating())continue;
            input("请分享一个今天可以实践的生活小建议。");
            tap(findChatSendButton(12000));
            waitChat();

            // Check completion; if WebView hasn't refreshed yet, wait and force re-enter once.
            for(int checkTry=0;checkTry<2;checkTry++){
                Ui after=center(checkTry==1);
                scrollWelfareToTop();
                after=waitPage(5000);
                if(after!=null&&after.dailyCompleted())return true;
                sleep(1500);
            }
        }
        return false;
    }

    boolean runCounted(String id,TaskInfo initial)throws Exception{
        // Some accounts/A-B variants omit the "(0/3)" fraction on template/fun tasks (1-shot task with "已领取" when done).
        if(!initial.hasProgress()){
            Ui cur=waitPage(4000);
            if(cur!=null){
                int[] quick=cur.progressForId(id);
                if(quick!=null){
                    if(quick[0]>=quick[1])return true;
                    initial.done=quick[0];initial.total=quick[1];
                }
            }
            if(!initial.hasProgress()){
                State.log(service,Rules.nameOf(id)+"：未显示次数上限，按单次任务直接执行");
                Ui current=waitPage(4000);
                Ui.LearningTurn turn=null;
                if("same_template".equals(id))sameTemplate();
                else if("fun".equals(id))turn=fun(current);
                else if("writing".equals(id))writing(0);
                else if("photo_question".equals(id))photo();
                else edit(0);
                waitChat(turn);
                center(false);
                dismissOverlays();
                return true;
            }
        }
        int expectedTotal=initial.total;
        int maxAttempts=expectedTotal+2;
        int stalled=0;

        for(int attempt=0;attempt<maxAttempts;attempt++){
            check();
            int[] p=locateProgress(id);
            if(p==null){
                Ui snap=read();
                State.log(service,Rules.nameOf(id)+"：暂未读到进度，刷新福利中心后重试（"+(snap!=null?snap.describe():"无页面")+"）");
                p=locateProgress(id);
                if(p==null)throw new IllegalStateException("未能定位任务进度");
            }
            State.log(service,Rules.nameOf(id)+" 当前进度："+format(p[0],p[1]));
            if(p[0]>=p[1])return true;

            Ui current=waitPage(5000);
            Ui.LearningTurn turn=null;
            if("same_template".equals(id))sameTemplate();
            else if("fun".equals(id))turn=fun(current);
            else if("writing".equals(id))writing(p[0]);
            else if("photo_question".equals(id))photo();
            else edit(p[0]);

            waitChat(turn);

            int[] next=null;
            for(int verify=0;verify<3;verify++){
                center(verify==2);
                next=locateProgress(id);
                if(next!=null&&next[0]>p[0])break;
                sleep(1500);
            }
            if(next!=null&&next[0]>=next[1])return true;
            if(next!=null&&next[0]>p[0]){
                stalled=0;
            }else{
                stalled++;
                State.log(service,Rules.nameOf(id)+" 提交后进度暂未变化（第"+stalled+"次）");
                if("same_template".equals(id)&&!lastTemplateTitle.isEmpty()){
                    State.addIgnoredTemplate(service,lastTemplateTitle);
                    lastTemplateTitle="";
                }
                if(stalled>=2)return false;
            }
        }
        int[] finalP=locateProgress(id);
        return finalP!=null&&finalP[0]>=finalP[1];
    }

    void sameTemplate()throws Exception{
        DisplayMetrics dm=metrics();
        Set<String> triedCards=new HashSet<>();
        for(int pickTry=0;pickTry<6;pickTry++){
            check();
            State.log(service,"同款模版：寻找可用做同款卡片（第"+(pickTry+1)+"次挑选）");
            Ui.Node target=null;
            int rowCenterY=Math.round(dm.heightPixels*0.62f);
            long findEnd=System.currentTimeMillis()+20000;
            boolean resetTop=false;
            int moves=0;
            while(System.currentTimeMillis()<findEnd){
                if(dismissOverlays())continue;
                Ui u=waitPage(5000);
                if(u==null)continue;
                List<Ui.Node> candidates=new ArrayList<>();
                for(Ui.Node n:u.nodes){
                    if(!n.shown())continue;
                    String t=Rules.normalized(n.text);
                    String d=Rules.normalized(n.desc);
                    if((t.contains("做同款")&&!t.contains("得积分"))||d.contains("做同款")){
                        candidates.add(n);
                    }
                }
                if(candidates.isEmpty()&&u.contains("试试大家都在玩的模版")){
                    Ui.Node block=u.section("试试大家都在玩的模版");
                    int rightSafe=dm.widthPixels-Math.round(12*dm.density);
                    for(Ui.Node n:u.nodes){
                        if(n.shown()&&Ui.inside(n,block)&&(n.clickable||"android.widget.Button".equals(n.cls))
                            &&n.rect.width()>Math.round(60*dm.density)&&n.rect.height()>Math.round(90*dm.density)
                            &&n.rect.centerX()>0&&n.rect.centerX()<rightSafe
                            &&n.rect.bottom<dm.heightPixels-Math.round(16*dm.density)){
                            candidates.add(n);
                        }
                    }
                }
                Collections.sort(candidates,(a,b)->Integer.compare(a.rect.left,b.rect.left));
                for(Ui.Node c:candidates){
                    rowCenterY=c.rect.centerY();
                    String cardLabel=(c.text+" "+c.desc).replace("做同款","").trim();
                    if(!cardLabel.isEmpty()&&State.isTemplateIgnored(service,cardLabel)){
                        State.log(service,"同款模版：跳过已忽略卡片「"+cardLabel+"」");
                        continue;
                    }
                    String key=cardLabel.isEmpty()?c.rect.toShortString():Rules.normalized(cardLabel);
                    if(triedCards.contains(key))continue;
                    triedCards.add(key);
                    target=c;
                    break;
                }
                if(target!=null)break;
                if(!candidates.isEmpty()){
                    // Visible cards are all ignored or already tried; swipe carousel left to reveal more.
                    State.log(service,"同款模版：当前卡片均已忽略，横向左滑换下一批模版");
                    service.gesture(dm.widthPixels*0.84f,rowCenterY,dm.widthPixels*0.16f,rowCenterY,420);
                    sleep(800);
                    continue;
                }
                if(moves++<4){
                    if(!resetTop){scrollWelfareToTop();resetTop=true;}
                    else swipeUp();
                }else sleep(600);
            }
            if(target==null)throw new IllegalStateException("未找到可用的做同款卡片");
            tap(target,target.rect.height()>Math.round(90*dm.density)?.85f:.5f);

            long end=System.currentTimeMillis()+15000;
            Ui detail=null;
            Ui.Node sendBtn=null;
            while(System.currentTimeMillis()<end){
                detail=waitPage(5000);
                if(detail!=null){
                    sendBtn=detail.findTemplateSendButton(dm.widthPixels,dm.heightPixels);
                    if(sendBtn!=null)break;
                }
                sleep(450);
            }
            if(sendBtn==null||detail==null)throw new IllegalStateException("未找到同款模版发送按钮");

            String title=detail.templateTitle(dm.heightPixels);
            String prompt=detail.templatePromptText(dm.heightPixels);
            String inspectText=title+" "+prompt;
            if(!title.isEmpty()&&State.isTemplateIgnored(service,title)){
                State.log(service,"同款模版：详情页命中忽略名单「"+title+"」，退回换卡");
                pressBack();
                continue;
            }
            if(Rules.isVideoTemplate(inspectText)){
                String tag=!title.isEmpty()?title:(prompt.length()>14?prompt.substring(0,14):prompt);
                State.log(service,"同款模版：检测到视频/动效提示词，拦截不发并拉黑「"+tag+"」");
                State.addIgnoredTemplate(service,tag);
                pressBack();
                continue;
            }
            lastTemplateTitle=title;
            State.log(service,"同款模版：安检通过（"+(title.isEmpty()?"默认模版":title)+"），直接提交");
            tap(sendBtn);
            return;
        }
        throw new IllegalStateException("连续尝试多个同款模版均被过滤，请检查忽略名单");
    }

    Ui.LearningTurn fun(Ui ui)throws Exception{
        long end=System.currentTimeMillis()+25000;int moves=0;boolean resetTop=false;
        while(System.currentTimeMillis()<end){
            if(dismissOverlays()){ui=waitPage(5000);continue;}
            if(ui==null||!ui.contains(FUN)){
                if(moves++<4){
                    if(!resetTop){scrollWelfareToTop();resetTop=true;}
                    else swipeUp();
                }else sleep(700);
                ui=waitPage(5000);
                continue;
            }
            DisplayMetrics screen=metrics();
            boolean anchorVisible=false;
            int anchorBottom=0;
            int lowerBound=screen.heightPixels-Math.round(32*screen.density);
            for(Ui.Node n:ui.nodes){
                if(!n.shown())continue;
                String t=Rules.normalized(n.text+" "+n.desc);
                if(t.contains(Rules.normalized(FUN))){
                    anchorVisible=true;
                    anchorBottom=Math.max(anchorBottom,n.rect.bottom);
                }
            }
            if(anchorVisible){
                for(Ui.Node n:ui.nodes){
                    if(!n.shown()||n.rect.top<=anchorBottom)continue;
                    String t=Rules.normalized(n.text+" "+n.desc);
                    if(t.equals("换一波")||t.equals("每日任务")||t.contains("当日凌晨0点更新任务")){
                        lowerBound=Math.min(lowerBound,n.rect.top+Math.round(8*screen.density));
                    }
                }
            }
            List<Ui.Node> cards=new ArrayList<>();
            if(anchorVisible){
                int tol=Math.round(12*screen.density);
                int minW=Math.round(45*screen.density);
                int minH=Math.round(24*screen.density);
                for(Ui.Node n:ui.nodes){
                    if(!n.shown())continue;
                    if(n.rect.top<anchorBottom-tol||n.rect.bottom>lowerBound)continue;
                    String nt=Rules.normalized(n.text);
                    String nd=Rules.normalized(n.desc);
                    if(nt.equals("换一波")||nt.equals("领取")||nt.equals("已领取")||nt.matches("[\\d\\s()/]+"))continue;
                    boolean isAsk=nt.equals("去提问")||nd.equals("去提问")||nt.contains("去提问")||nd.contains("去提问");
                    boolean isCard=(n.cls.equals("android.widget.Button")||n.clickable)&&n.rect.width()>=minW&&n.rect.height()>=minH&&(!nt.isEmpty()||!nd.isEmpty());
                    if(isAsk||isCard)cards.add(n);
                }
            }
            if(!cards.isEmpty()){
                Collections.sort(cards,(a,b)->{
                    boolean aAsk=Rules.normalized(a.text+a.desc).contains("去提问");
                    boolean bAsk=Rules.normalized(b.text+b.desc).contains("去提问");
                    if(aAsk!=bAsk)return aAsk?-1:1;
                    int row=Integer.compare(a.rect.top,b.rect.top);
                    return Math.abs(a.rect.top-b.rect.top)>Math.round(20*screen.density)?row:Integer.compare(a.rect.left,b.rect.left);
                });
                Ui.Node pick=cards.get(0);
                State.log(service,"趣味问答：打开任务卡片");
                boolean exactAsk=Rules.normalized(pick.text).equals("去提问")||Rules.normalized(pick.desc).equals("去提问");
                Ui.LearningTurn turn=new Ui.LearningTurn(learningDrafts,pick);
                tap(pick,exactAsk?.5f:.83f);
                return turn;
            }
            if(anchorVisible&&Rules.cardsBelowHeading(anchorBottom,screen.heightPixels)&&moves++<4){
                State.log(service,"趣味问答：标题靠近底部，向上滚动显示卡片");
                service.gesture(screen.widthPixels*.5f,screen.heightPixels*.85f,screen.widthPixels*.5f,screen.heightPixels*.53f,450);
                sleep(800);ui=waitPage(5000);continue;
            }
            if(moves++<4)swipeUp();
            else sleep(900);
            ui=waitPage(5000);
        }
        throw new IllegalStateException("趣味卡片未加载出来");
    }

    boolean sendLearningDraft(Ui.LearningTurn turn,Ui page)throws Exception{
        Ui.Node send=turn.observe(page);
        for(int i=0;send==null && !turn.closed && turn.candidate!=null && i<5;i++){
            sleep(300);
            send=turn.observe(read());
        }
        if(send==null){
            if(turn.candidate!=null)turn.closed=true;
            return false;
        }
        tapNode(send,.5f,false);
        State.log(service,"趣味问答：检测到新预填题目，已点击发送，等待核验");
        return true;
    }

    void tapWelfareAction(String label,int scroll)throws Exception{
        DisplayMetrics dm=metrics();
        Ui.Node btn=findOrThrowEither(label,30000,scroll);
        if(btn.rect.bottom>dm.heightPixels*.90f){
            swipeUp();
            Ui afterScroll=waitPage(3000);
            if(afterScroll!=null){
                Ui.Node moved=afterScroll.either(label);
                if(moved!=null)btn=moved;
            }
        }
        tap(btn);
        long leaveEnd=System.currentTimeMillis()+4500;
        while(System.currentTimeMillis()<leaveEnd){
            Ui cur=waitPage(2000);
            if(cur!=null&&!cur.welfare())return;
            sleep(300);
        }
        Ui retryUi=read();
        Ui.Node retryBtn=retryUi!=null?retryUi.either(label):null;
        if(retryBtn!=null){
            if(!tapNative(retryBtn))tapGesture(retryBtn);
            sleep(800);
        }
    }

    void writing(int done)throws Exception{
        tapWelfareAction("去写作",6);
        findEither("选择写作类型",15000,0);
        Ui.Node topic=findEither("请输入你要写的主题",12000,0);
        if(topic!=null)tap(topic);
        String[] themes={"写一首关于清晨阳光的简短小诗。","写一段描写安静小花园的短文。","写一个关于友善小猫的简短故事。"};
        input(themes[done%themes.length]);
        tap(findChatSendButton(12000));
    }

    void photo()throws Exception{
        State.log(service,"拍题：打开相机入口");
        tap(findOrThrow("去拍题",false,30000,6));
        long end=System.currentTimeMillis()+8000;
        Ui camera=waitPage(6000);
        while((camera==null||!camera.camera())&&!service.lastActivity.endsWith("CameraCaptureActivity")&&System.currentTimeMillis()<end){
            sleep(400);camera=waitPage(5000);
        }
        if(camera==null||(!camera.camera()&&!service.lastActivity.endsWith("CameraCaptureActivity"))){
            throw new IllegalStateException("拍题相机未打开，请检查相机权限");
        }
        boolean sample=camera.sampleReady();
        for(int attempt=0;!sample&&attempt<3;attempt++){
            State.log(service,"拍题：打开案例演示，第"+(attempt+1)+"次");
            Ui.Node entry=camera.either("案例演示");
            if(entry==null)entry=camera.findContains("案例");
            if(entry==null)entry=camera.findContains("示例");
            if(entry!=null&&attempt<2)tap(entry);
            else{
                DisplayMetrics dm=metrics();
                float tapX=dm.widthPixels*(540f/720f);
                float tapY=statusBarHeight()+dm.density*46f;
                check();
                service.gesture(tapX,tapY,tapX,tapY,80);
                sleep(900);
            }
            long sampleDeadline=System.currentTimeMillis()+6500;
            do{
                camera=waitPage(5000);
                sample=camera!=null&&camera.sampleReady();
                if(sample)break;
                sleep(400);
            }while(System.currentTimeMillis()<sampleDeadline);
        }
        if(!sample)throw new IllegalStateException("拍题案例页未打开");
        State.log(service,"拍题：已确认内置示例，提交示例题");
        tap(findOrThrow("拍摄",true,10000,0));
        State.log(service,"拍题：等待裁剪确认");
        tap(findOrThrow("确认",false,15000,0));
        State.log(service,"拍题：示例已发送，等待解析");
    }

    void edit(int done)throws Exception{
        tap(findOrThrowEither("去P图",30000,6));
        Ui.Node ip=findEither("IP角色",15000,0);
        if(ip==null)throw new IllegalStateException("未找到 IP角色（请先允许元宝访问相册）");
        tap(ip);
        Ui.Node tomato=findEither("小番茄",5000,0);
        if(tomato==null){
            // First-time gallery permission popup may have swallowed the IP tab tap; retry tapping IP角色 once.
            Ui retryIp=waitPage(3000);
            if(retryIp!=null){
                Ui.Node ip2=retryIp.either("IP角色");
                if(ip2!=null)tap(ip2);
            }
            tomato=findOrThrowEither("小番茄",12000,0);
        }
        tap(tomato);
        DisplayMetrics dm=metrics();
        Ui.PhotoPlan plan=new Ui.PhotoPlan(done,dm.widthPixels,dm.heightPixels);
        try{
            sendPhotoEdit(plan,dm.density);
        }catch(IllegalStateException failure){
            State.log(service,"P图排查："+plan.diagnostic(read()));
            throw failure;
        }
    }

    void sendPhotoEdit(Ui.PhotoPlan plan,float density)throws Exception{
        long end=System.currentTimeMillis()+15000;
        long stableSince=0;
        boolean prepared=false;
        while(System.currentTimeMillis()<end){
            Ui sheet=waitPage(2000);
            Ui.Node item=plan.next(sheet);
            if(item!=null){
                tapNode(item,.5f,false);
                if(plan.effect!=null){prepared=true;break;}
                stableSince=0;
                continue;
            }
            if(!plan.scrolled&&plan.swipeY>0){
                plan.scrolled=true;
                service.gesture(plan.w*.80f,plan.swipeY,plan.w*.25f,plan.swipeY,380);
                sleep(450);
                continue;
            }
            if(plan.canWrite(sheet)){
                if(stableSince==0)stableSince=System.currentTimeMillis();
                if(System.currentTimeMillis()-stableSince>=800){
                    State.log(service,"P图：当前未找到可用预设，改用小番茄和文字修图指令");
                    if(!plan.promptMatches(sheet)){
                        Ui.Node editor=plan.field(sheet);
                        if(editor==null)throw new IllegalStateException("P图输入框消失");
                        if(!editor.focused)tapNode(editor,.5f,false);
                        Ui focused=read();
                        if(!plan.canWrite(focused))throw new IllegalStateException("P图输入框或角色已变化");
                        Ui.Node target=plan.field(focused);
                        boolean written=service.onMain(()->{
                            AccessibilityNodeInfo root=Ui.targetRoot(service);
                            if(root==null)return false;
                            try{return TARGET.equals(Ui.value(root.getPackageName()))&&setText(root,target,plan.prompt());}
                            finally{root.recycle();}
                        });
                        if(!written)throw new IllegalStateException("P图输入框未接受修图指令");
                    }
                    prepared=true;
                    break;
                }
            }else stableSince=0;
            sleep(400);
        }
        if(!prepared)throw new IllegalStateException("未找到可用P图特效或安全的角色输入框");
        long chipEnd=System.currentTimeMillis()+10000;
        while(System.currentTimeMillis()<chipEnd){
            Ui page=waitPage(2000);
            if(plan.ready(page)){
                Ui.Node send=plan.sendButton(page,density);
                if(send!=null){
                    tapNode(send,.5f,false);
                    long leaveEnd=System.currentTimeMillis()+8000;
                    while(System.currentTimeMillis()<leaveEnd){
                        Ui after=waitPage(2000);
                        if(after!=null&&(after.generating()||after.chatReady()||after.welfare()))return;
                        sleep(450);
                    }
                    throw new IllegalStateException("P图发送后未确认进入生成页面");
                }
            }
            sleep(400);
        }
        throw new IllegalStateException("未确认P图指令或发送按钮");
    }

    Ui openMall()throws Exception{
        Ui cur=waitPage(4000);
        if(cur!=null&&cur.mallPage())return cur;
        Ui top=center(false);
        int height=metrics().heightPixels;
        String previous=null;
        int unchanged=0;
        int moves=0;
        boolean finalRead=false;
        while(true){
            if(top!=null && top.mallPage())return top;
            Ui.Node entry=top==null?null:top.mallEntry(height);
            if(entry!=null){
                int pts=top.readPoints(height);
                if(pts>=0)State.setLastPoints(service,pts);
                State.log(service,"积分兑换：进入兑换商城（回滑 "+moves+" 次）");
                tap(entry);
                break;
            }
            if(finalRead)throw new IllegalStateException("回滑 "+moves+" 次后仍未找到「兑换商城」入口");
            String current=top==null?"":top.stableDescribe();
            unchanged=!current.isEmpty() && current.equals(previous)?unchanged+1:0;
            if(moves>=5 || unchanged>=2 || top==null || !top.welfare()){
                // One last WebView refresh without swiping on an unrelated page.
                finalRead=true;
                sleep(500);
            }else{
                previous=current;
                swipeDown();
                moves++;
            }
            top=waitPage(4000);
        }
        long end=System.currentTimeMillis()+10000;
        while(System.currentTimeMillis()<end){
            Ui u=waitPage(4000);
            if(u!=null&&u.mallPage())return u;
            sleep(500);
        }
        throw new IllegalStateException("未能打开兑换商城页面");
    }

    void scrollMallToTop()throws Exception{
        Ui u=waitPage(3500);
        if(u!=null){
            Ui.Node backTop=u.either("回到顶部");
            if(backTop==null)backTop=u.findContains("回到顶部");
            if(backTop!=null){tap(backTop);sleep(500);return;}
        }
        String prev="";
        for(int i=0;i<6;i++){
            u=waitPage(3000);
            if(u!=null&&u.contains("全部商品")&&!u.contains("回到顶部"))return;
            String d=u!=null?u.stableDescribe():"";
            if(i>0&&!d.isEmpty()&&d.equals(prev))return;
            prev=d;
            swipeDown();
        }
    }

    int readMallPoints()throws Exception{
        Ui u=waitPage(4000);
        if(u==null)return -1;
        int pts=u.readPoints(metrics().heightPixels);
        if(pts>=0)State.setLastPoints(service,pts);
        return pts;
    }

    void checkMallStatus()throws Exception{
        List<MallCatalog.Item> targets=MallCatalog.sortedForRedeem(State.redeemItems(service));
        if(targets.isEmpty()){
            State.setLastRedeemSummary(service,"未勾选商品");
            return;
        }
        State.log(service,"积分兑换：正在核对商城余额与勾选商品状态…");
        Ui mall=openMall();
        DisplayMetrics dm=metrics();
        int balance=mall.readPoints(dm.heightPixels);
        if(balance>=0)State.setLastPoints(service,balance);

        Map<String,String> statuses=new LinkedHashMap<>();
        for(MallCatalog.Item item:targets){
            if(balance>=0&&balance<item.cost){
                statuses.put(item.name,"积分不足");
            }
        }
        // Only scan mall cards for items we still need live button status for.
        if(statuses.size()<targets.size()){
            scrollMallToTop();
            String prevDesc="";
            for(int step=0;step<14&&statuses.size()<targets.size();step++){
                check();
                Ui page=waitPage(4000);
                if(page==null||!page.mallPage())break;
                for(MallCatalog.Item item:targets){
                    if(statuses.containsKey(item.name))continue;
                    Ui.MallCardMatch m=page.findMallCard(item.name,dm.widthPixels,dm.heightPixels);
                    if(m.found&&m.actionNode!=null){
                        if(!"兑换".equals(m.actionText)){
                            statuses.put(item.name,m.actionText);
                        }else{
                            // Peek inside product drawer (read-only) to distinguish "立即兑换" vs "兑换已达上限".
                            tapGesture(m.actionNode);
                            String drawerState="可兑换";
                            long peekEnd=System.currentTimeMillis()+4500;
                            while(System.currentTimeMillis()<peekEnd){
                                Ui dr=waitPage(2000);
                                if(dr!=null){
                                    if(dr.contains("兑换已达上限")||dr.contains("已达上限")||dr.contains("今日已兑")){drawerState="今日已达上限";break;}
                                    if(dr.contains("补货中")||dr.contains("已兑完")||dr.contains("已抢光")){drawerState="库存不足";break;}
                                    if(dr.either("立即兑换")!=null){drawerState="可兑换";break;}
                                }
                                sleep(300);
                            }
                            pressBack();
                            sleep(400);
                            statuses.put(item.name,drawerState);
                        }
                    }
                }
                if(statuses.size()>=targets.size())break;
                String d=page.stableDescribe();
                if(step>0&&!d.isEmpty()&&d.equals(prevDesc))break;
                prevDesc=d;
                swipeUp();
            }
        }
        List<String> parts=new ArrayList<>();
        for(MallCatalog.Item item:targets){
            String st=statuses.containsKey(item.name)?statuses.get(item.name):"未上架";
            parts.add(item.name+"("+st+")");
        }
        String summary=(balance>=0?"余 "+balance+" 积分 · ":"")+String.join("、",parts);
        State.setLastRedeemSummary(service,summary);
        State.log(service,"商城状态核对完成："+summary);
    }

    void runAutoRedeem()throws Exception{
        List<MallCatalog.Item> targets=MallCatalog.sortedForRedeem(State.redeemItems(service));
        if(targets.isEmpty()){
            State.log(service,"积分兑换：已开启自动兑换，但尚未勾选商品，跳过");
            State.setLastRedeemSummary(service,"未勾选商品");
            return;
        }
        State.log(service,"积分兑换：开始检查余额与目标清单（共 "+targets.size()+" 项，按低价优先）");
        Ui mall=openMall();
        DisplayMetrics dm=metrics();
        int balance=mall.readPoints(dm.heightPixels);
        if(balance>=0){
            State.setLastPoints(service,balance);
            State.log(service,"积分兑换：当前可用积分 "+balance);
        }else{
            State.log(service,"积分兑换：暂未读到顶部积分，尝试继续按清单核验");
        }

        int minCost=targets.get(0).cost;
        if(balance>=0&&balance<minCost){
            String msg="当前积分 "+balance+" 不足最低门槛（"+targets.get(0).name+" 需 "+minCost+"），无法兑换";
            State.log(service,"积分兑换："+msg);
            State.setLastRedeemSummary(service,"积分不足，无法兑换（余额 "+balance+"）");
            return;
        }

        List<String> redeemed=new ArrayList<>();
        List<String> skipped=new ArrayList<>();
        boolean stoppedForBind=false;

        for(MallCatalog.Item item:targets){
            check();
            if(balance>=0&&balance<item.cost){
                State.log(service,"积分兑换：剩余积分 "+balance+" 不足「"+item.name+"」（需 "+item.cost+"），结束本轮");
                break;
            }
            Ui u=openMall();
            int latestPts=u.readPoints(dm.heightPixels);
            if(latestPts>=0){balance=latestPts;State.setLastPoints(service,balance);}
            if(balance>=0&&balance<item.cost)break;

            // Search for target card in "全部商品" (sorted low-to-high cost).
            Ui.MallCardMatch match=null;
            for(int pass=0;pass<2;pass++){
                if(pass==1)scrollMallToTop();
                String prevDesc="";
                for(int step=0;step<14;step++){
                    check();
                    Ui page=waitPage(4000);
                    if(page==null||!page.mallPage())break;
                    Ui.MallCardMatch m=page.findMallCard(item.name,dm.widthPixels,dm.heightPixels);
                    if(m.found&&m.actionNode!=null){match=m;break;}
                    if(m.found&&m.actionNode==null){
                        // Card title is at very bottom edge; scroll slightly to reveal its button.
                        service.gesture(dm.widthPixels*.5f,dm.heightPixels*.72f,dm.widthPixels*.5f,dm.heightPixels*.45f,360);
                        sleep(500);
                        Ui page2=waitPage(3500);
                        if(page2!=null){
                            Ui.MallCardMatch m2=page2.findMallCard(item.name,dm.widthPixels,dm.heightPixels);
                            if(m2.found&&m2.actionNode!=null){match=m2;break;}
                        }
                    }
                    String d=page.stableDescribe();
                    if(step>0&&!d.isEmpty()&&d.equals(prevDesc))break;
                    prevDesc=d;
                    service.gesture(dm.widthPixels*.5f,dm.heightPixels*.74f,dm.widthPixels*.5f,dm.heightPixels*.38f,400);
                    sleep(550);
                }
                if(match!=null)break;
            }

            if(match==null){
                State.log(service,"积分兑换：商城未找到「"+item.name+"」，跳过");
                skipped.add(item.name+"(未上架)");
                continue;
            }
            if(Rules.isRedeemUnavailable(match.actionText)||!"兑换".equals(match.actionText)){
                State.log(service,"积分兑换：「"+item.name+"」当前状态为「"+match.actionText+"」，跳过");
                skipped.add(item.name+"("+match.actionText+")");
                continue;
            }

            State.log(service,"积分兑换：打开「"+item.name+"」（"+item.cost+" 积分，坐标 "+match.actionNode.rect.centerX()+","+match.actionNode.rect.centerY()+"）");
            tapGesture(match.actionNode);

            // Wait for product confirmation drawer -> either "立即兑换" or limit/stock notice
            Ui.Node confirmBtn=null;
            String drawerBlock="";
            long drawerEnd=System.currentTimeMillis()+6500;
            while(System.currentTimeMillis()<drawerEnd){
                Ui dr=waitPage(2500);
                if(dr!=null){
                    if(dr.contains("兑换已达上限")||dr.contains("已达上限")||dr.contains("今日已兑")){
                        drawerBlock="今日已达上限";break;
                    }
                    if(dr.contains("补货中")||dr.contains("已兑完")||dr.contains("已抢光")){
                        drawerBlock="库存不足";break;
                    }
                    if(dr.contains("积分不足")){
                        drawerBlock="积分不足";break;
                    }
                    Ui.Node btn=dr.either("立即兑换");
                    if(btn!=null){confirmBtn=btn;break;}
                }
                sleep(350);
            }
            if(!drawerBlock.isEmpty()){
                State.log(service,"积分兑换：「"+item.name+"」"+drawerBlock+"，跳过");
                skipped.add(item.name+"("+drawerBlock+")");
                pressBack();
                continue;
            }
            if(confirmBtn==null){
                State.log(service,"积分兑换：「"+item.name+"」未弹出立即兑换确认页，返回继续");
                skipped.add(item.name+"(未弹出确认页)");
                pressBack();
                continue;
            }
            tapGesture(confirmBtn);

            // Wait for "去使用" popup or error message
            Ui.Node useNowBtn=null;
            String failReason="";
            long waitResEnd=System.currentTimeMillis()+8000;
            while(System.currentTimeMillis()<waitResEnd){
                Ui resPage=waitPage(3000);
                if(resPage!=null){
                    Ui.Node btn=resPage.either("去使用");
                    if(btn!=null){useNowBtn=btn;break;}
                    if(resPage.contains("积分不足")){failReason="积分不足";break;}
                    if(resPage.contains("已达上限")||resPage.contains("限兑换")){failReason="今日已达限购上限";break;}
                    if(resPage.contains("补货中")||resPage.contains("已抢光")||resPage.contains("库存不足")){failReason="库存不足";break;}
                }
                sleep(450);
            }

            if(useNowBtn==null){
                State.log(service,"积分兑换：「"+item.name+"」未兑换成功（"+(failReason.isEmpty()?"未见去使用弹窗":failReason)+"）");
                if(!failReason.isEmpty())skipped.add(item.name+"("+failReason+")");
                pressBack();
                continue;
            }

            redeemed.add(item.name);
            if(balance>=0)balance=Math.max(0,balance-item.cost);
            State.log(service,"积分兑换：已成功兑换「"+item.name+"」，点击去使用");
            tapGesture(useNowBtn);

            // Wait for order detail page
            Ui orderPage=null;
            long orderEnd=System.currentTimeMillis()+8000;
            while(System.currentTimeMillis()<orderEnd){
                Ui p=waitPage(3000);
                if(p!=null&&p.orderDetailPage()){orderPage=p;break;}
                sleep(450);
            }
            if(orderPage!=null){
                if(orderPage.orderNeedsBinding()){
                    State.log(service,"积分兑换：「"+item.name+"」需先手动绑定对应账号（如QQ/手机号），已自动返回并稍后弹窗提醒");
                    State.setPendingBindNotice(service,item.name);
                    stoppedForBind=true;
                    pressBack();
                    break;
                }
                Ui.Node useBtn=orderPage.either("立即使用");
                if(useBtn!=null){
                    State.log(service,"积分兑换：点击立即使用「"+item.name+"」");
                    tapGesture(useBtn);
                    long useEnd=System.currentTimeMillis()+5000;
                    while(System.currentTimeMillis()<useEnd){
                        Ui afterUse=waitPage(2500);
                        if(afterUse!=null){
                            if(afterUse.orderUsed()){
                                State.log(service,"积分兑换：「"+item.name+"」已确认使用");
                                break;
                            }
                            if(afterUse.orderNeedsBinding()){
                                State.log(service,"积分兑换：「"+item.name+"」使用时提示需要绑定账号，已自动返回并稍后提醒");
                                State.setPendingBindNotice(service,item.name);
                                stoppedForBind=true;
                                break;
                            }
                            if(afterUse.contains("只能使用一次")||afterUse.contains("使用上限")||afterUse.contains("明天再试")){
                                State.log(service,"积分兑换：「"+item.name+"」已兑换并存入奖品记录（同类权益今日已达使用次数上限）");
                                break;
                            }
                        }
                        sleep(450);
                    }
                }
                pressBack();
                sleep(600);
                if(stoppedForBind)break;
            }
            // Refresh real balance back in mall
            int refreshed=readMallPoints();
            if(refreshed>=0)balance=refreshed;
        }

        if(stoppedForBind){
            String msg="已兑换 "+redeemed.size()+" 项，但需先手动绑定账号后方可使用";
            State.setLastRedeemSummary(service,msg);
        }else if(!redeemed.isEmpty()){
            String msg="成功兑换 "+String.join("、",redeemed)+(balance>=0?"（余 "+balance+" 积分）":"");
            State.setLastRedeemSummary(service,msg);
            State.log(service,"积分兑换完成："+msg);
        }else{
            String msg="今日无可兑项"+(skipped.isEmpty()?"（余额 "+balance+"）":"（"+String.join("，",skipped)+(balance>=0?"；余 "+balance+" 积分":"")+"）");
            State.setLastRedeemSummary(service,msg);
            State.log(service,"积分兑换结束："+msg);
        }
    }

    // ==================== Account Recognition & Switching ====================

    Ui openSidebar()throws Exception{
        String lastSig="";
        int sameCount=0;
        for(int i=0;i<10;i++){
            check();
            if(dismissOverlays())continue;
            Ui u=waitPage(4000);
            if(u==null){
                service.bringYuanbaoForward();sleep(1800);continue;
            }
            if(u.drawerOpen())return u;
            String sig=u.stableDescribe();
            if(sig.equals(lastSig)){
                sameCount++;
                if(sameCount>=4){
                    State.log(service,"侧边栏自检：页面连续无响应，中止打开侧边栏（"+sig+"）");
                    return null;
                }
            }else{lastSig=sig;sameCount=0;}
            if(u.settingsPage()||u.accountSettingsPage()){
                leaveSettings();continue;
            }
            if(u.welfare()||u.mallPage()||u.orderDetailPage()){
                pressBack();continue;
            }
            Ui.Node drawer=u.either("抽屉页入口");
            if(drawer!=null){tap(drawer);sleep(700);continue;}
            pressBack();
        }
        return null;
    }

    /** Reliably exits Settings / Account Settings across OEMs using Back + top-left arrow fallback. */
    void leaveSettings()throws Exception{
        DisplayMetrics dm=metrics();
        for(int i=0;i<6;i++){
            check();
            Ui u=waitPage(2500);
            if(u==null||(!u.settingsPage()&&!u.accountSettingsPage()))return;
            if(i%2==0){
                pressBack();
            }else{
                Ui.Node backBtn=null;
                String[] labels=u.accountSettingsPage()
                    ?new String[]{"退出设置页面","返回","返回上一页","关闭","抽屉页入口"}
                    :new String[]{"退出设置页面","返回","返回上一页","关闭"};
                for(String lbl:labels){
                    backBtn=u.either(lbl);
                    if(backBtn!=null)break;
                }
                if(backBtn==null){
                    int maxTop=(int)(dm.heightPixels*0.18f);
                    int maxLeft=(int)(dm.widthPixels*0.24f);
                    for(Ui.Node n:u.nodes){
                        if(n.shown()&&n.clickable&&n.rect.top<maxTop&&n.rect.left<maxLeft&&n.rect.width()<dm.widthPixels*0.25f){
                            backBtn=n;break;
                        }
                    }
                }
                if(backBtn!=null)tapGesture(backBtn);
                else service.gesture(dm.widthPixels*0.10f,statusBarHeight()+dm.density*28f,dm.widthPixels*0.10f,statusBarHeight()+dm.density*28f,70);
                sleep(750);
            }
        }
    }

    void syncCurrentAccount(String hintProvider)throws Exception{
        Ui cur=waitPage(4000);
        if(cur==null)return;
        // Fast path: if chat home greeting matches an already-known slot that already has an avatar, switch active immediately.
        String fastNick=cur.homeGreetingNickname();
        if(!fastNick.isEmpty()){
            String known=Accounts.findSlotByNickname(service,fastNick);
            if(!known.isEmpty()){
                Accounts.Profile p=Accounts.get(service,known);
                if(p!=null&&p.avatarPath!=null&&!p.avatarPath.isEmpty()&&new java.io.File(p.avatarPath).exists()){
                    Accounts.setActiveId(service,known);
                    State.log(service,"账号识别：["+p.providerLabel()+"] "+p.nickname);
                    return;
                }
            }
        }

        // Open sidebar to capture avatar & nickname.
        Ui drawer=openSidebar();
        if(drawer==null)return;
        DisplayMetrics dm=metrics();
        Ui.Node avatarNode=drawer.findSidebarAvatar(dm.heightPixels);
        String nick=drawer.findSidebarNickname(avatarNode);
        if(nick.isEmpty())nick=fastNick;

        // If already known by nickname, just refresh avatar if missing and return.
        String provider=hintProvider==null?"":hintProvider;
        if(provider.isEmpty()&&!nick.isEmpty()){
            provider=Accounts.findSlotByNickname(service,nick);
        }

        java.io.File tempAvatar=new java.io.File(service.getFilesDir(),"avatar_tmp.png");
        boolean gotAvatar=avatarNode!=null&&service.captureRegionToFile(avatarNode.rect,tempAvatar);

        // If provider (WX vs QQ) is still unknown, inspect Settings -> Account Settings once.
        if(provider.isEmpty()){
            Ui.Node settingsBtn=drawer.either("设置");
            if(settingsBtn!=null){
                tap(settingsBtn);
                long sEnd=System.currentTimeMillis()+6000;
                Ui sPage=null;
                while(System.currentTimeMillis()<sEnd){
                    Ui p=waitPage(2500);
                    if(p!=null&&p.settingsPage()){sPage=p;break;}
                    sleep(350);
                }
                if(sPage!=null){
                    Ui.Node acctBtn=sPage.either("账号设置");
                    if(acctBtn!=null){
                        tap(acctBtn);
                        long aEnd=System.currentTimeMillis()+6500;
                        String lastAcctPage="";
                        while(System.currentTimeMillis()<aEnd){
                            Ui ap=waitPage(2500);
                            if(ap!=null&&ap.accountSettingsPage()){
                                lastAcctPage=ap.describe();
                                String detected=ap.detectProviderInAccountSettings();
                                if(!detected.isEmpty()){
                                    provider=detected;
                                    break;
                                }
                            }
                            sleep(400);
                        }
                        if(provider.isEmpty()&&!lastAcctPage.isEmpty()){
                            State.log(service,"账号设置页控件："+lastAcctPage);
                        }
                    }
                    leaveSettings();
                }
            }
        }

        if(provider.isEmpty()){
            if(tempAvatar.exists())tempAvatar.delete();
            State.log(service,"账号识别：暂未确认微信/QQ登录方式，先按当前会话继续");
            return;
        }

        java.io.File finalAvatar=Accounts.avatarFile(service,provider);
        String avatarPath="";
        if(gotAvatar&&tempAvatar.exists()){
            if(finalAvatar.exists())finalAvatar.delete();
            if(tempAvatar.renameTo(finalAvatar))avatarPath=finalAvatar.getAbsolutePath();
        }else if(finalAvatar.exists()){
            avatarPath=finalAvatar.getAbsolutePath();
        }

        Accounts.RegisterResult res=Accounts.registerOrUpdate(service,provider,nick,avatarPath);
        if(res.rejectedFull){
            State.log(service,"账号识别：本机 2 个账号槽已满，已拒绝录入第 3 个账号「"+nick+"」");
            if(gotAvatar&&finalAvatar.exists()&&Accounts.get(service,provider)==null)finalAvatar.delete();
        }else if(res.accepted){
            State.log(service,"账号识别："+(res.created?"已自动录入新槽位 ":"已识别 ")+"["+Accounts.providerLabel(provider)+"] "+nick);
        }
    }

    boolean switchToAccount(String targetProvider)throws Exception{
        Ui drawer=openSidebar();
        if(drawer==null)return false;
        Ui.Node settingsBtn=drawer.either("设置");
        if(settingsBtn==null){State.log(service,"切号失败：侧边栏未找到设置按钮");return false;}
        tap(settingsBtn);

        // Wait for Settings page & scroll to bottom "退出登录"
        long sEnd=System.currentTimeMillis()+8000;
        while(System.currentTimeMillis()<sEnd){
            Ui u=waitPage(2500);
            if(u!=null&&u.settingsPage())break;
            sleep(350);
        }
        Ui.Node logoutBtn=null;
        for(int s=0;s<6;s++){
            Ui u=waitPage(3000);
            if(u!=null){
                logoutBtn=u.either("退出登录");
                if(logoutBtn!=null)break;
            }
            swipeUp();
        }
        if(logoutBtn==null){State.log(service,"切号失败：设置页未找到退出登录");return false;}
        tap(logoutBtn);

        // Confirm logout dialog (red "退出登录" button in center dialog, higher than bottom row)
        long cEnd=System.currentTimeMillis()+6000;
        DisplayMetrics dm=metrics();
        while(System.currentTimeMillis()<cEnd){
            Ui u=waitPage(2500);
            if(u!=null){
                if(u.loginPage())break;
                List<Ui.Node> btns=u.findAll("退出登录",false);
                Ui.Node dialogConfirm=null;
                for(Ui.Node b:btns){
                    if(b.rect.centerY()<dm.heightPixels*0.78f){dialogConfirm=b;break;}
                }
                if(dialogConfirm!=null){tap(dialogConfirm);break;}
            }
            sleep(350);
        }

        // Wait for Login page (tap guest "登录" if logout landed on visitor home)
        Ui login=null;
        long lEnd=System.currentTimeMillis()+12000;
        while(System.currentTimeMillis()<lEnd){
            Ui u=waitPage(3000);
            if(u!=null){
                if(u.loginPage()){login=u;break;}
                if(u.visitorHome()){
                    Ui.Node loginNow=u.either("登录");
                    if(loginNow!=null)tap(loginNow);
                }
            }
            sleep(450);
        }
        if(login==null){State.log(service,"切号失败：未能进入元宝登录页");return false;}

        String loginLabel=Accounts.QQ.equals(targetProvider)?"QQ登录":"微信登录";
        Ui.Node loginBtn=login.either(loginLabel);
        if(loginBtn==null){State.log(service,"切号失败：登录页未找到「"+loginLabel+"」");return false;}
        State.log(service,"切号：点击「"+loginLabel+"」");
        tap(loginBtn);

        // Handle "服务协议及隐私保护 -> 同意" popup if shown
        long aEnd=System.currentTimeMillis()+4500;
        while(System.currentTimeMillis()<aEnd){
            Ui u=waitPage(2000);
            if(u!=null&&u.contains("服务协议")&&u.either("同意")!=null){
                State.log(service,"切号：同意元宝服务协议");
                tap(u.either("同意"));
                break;
            }
            String pkg=Ui.activePackage(service);
            if("com.tencent.mobileqq".equals(pkg)||"com.tencent.mm".equals(pkg))break;
            sleep(350);
        }

        // Wait up to 90s for login completion; safely handle QQ/WeChat third-party auth screens.
        Accounts.Profile expected=Accounts.get(service,targetProvider);
        String expectedNick=expected!=null?expected.nickname:"";
        boolean overlayShown=false;
        long authEnd=System.currentTimeMillis()+90000;
        awaitingExternalAuth=true;
        try{
            while(System.currentTimeMillis()<authEnd){
                check();
                String pkg=Ui.activePackage(service);
                if(TARGET.equals(pkg)){
                    if(overlayShown){OverlayNotice.clearAlert();overlayShown=false;}
                    dismissOverlays();
                    Ui u=read();
                    if(u!=null&&(u.chatReady()||u.welfare()||u.drawerOpen())){
                        String nick=u.homeGreetingNickname();
                        String matched=!nick.isEmpty()?Accounts.findSlotByNickname(service,nick):"";
                        if(!matched.isEmpty()&&!matched.equals(targetProvider)){
                            State.log(service,"切号核验失败：当前登录账号与目标「"+Accounts.providerLabel(targetProvider)+"」不符");
                            return false;
                        }
                        State.log(service,"切号成功：已进入 "+Accounts.providerLabel(targetProvider)+" 账号");
                        sleep(1000);
                        return true;
                    }
                }else if("com.tencent.mobileqq".equals(pkg)||"com.tencent.mm".equals(pkg)){
                    Ui ext=Ui.readAnyActive(service);
                    if(ext!=null){
                        String fullText=ext.describe();
                        Ui.Node allow=ext.either("同意");
                        if(allow==null)allow=ext.either("允许");
                        if(allow==null)allow=ext.either("授权登录");
                        // Only auto-tap if the target slot is already registered AND its exact nickname is verified on screen.
                        boolean verifiedKnown=!expectedNick.isEmpty()&&ext.contains(expectedNick);
                        if(verifiedKnown&&allow!=null&&!overlayShown){
                            State.log(service,"切号：授权页已核对账号「"+expectedNick+"」一致，自动确认登录");
                            tapGesture(allow);
                            sleep(1800);
                            continue;
                        }
                        if(!overlayShown){
                            overlayShown=true;
                            String label=Accounts.providerLabel(targetProvider);
                            State.log(service,"切号：等待人工确认 "+label+" 授权登录（已弹出浮窗提醒）");
                            OverlayNotice.show(service,"请确认 "+label+" 授权账号",
                                "请核对当前账号无误后手动点「同意 / 允许」，登录后助手将自动继续。",
                                ()->service.stopTasks());
                        }
                    }
                }
                sleep(650);
            }
        }finally{
            awaitingExternalAuth=false;
            if(overlayShown)OverlayNotice.clearAlert();
        }
        State.log(service,"切号超时：未能在规定时间内完成登录");
        return false;
    }
}

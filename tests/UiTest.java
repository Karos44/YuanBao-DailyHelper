package local.yuanbao.helper;

import android.graphics.Rect;

public class UiTest {
    static int checks;
    static void ok(boolean b){checks++;if(!b)throw new AssertionError("Ui check "+checks);}
    static Ui.Node add(Ui u,String text,String desc,String cls,int y){
        Ui.Node n=new Ui.Node();n.text=text;n.desc=desc;n.cls=cls;n.enabled=n.visible=true;
        n.rect=new Rect(48,y,542,y+48);u.nodes.add(n);return n;
    }
    public static void main(String[] args){
        // Chat homepage with direct Welfare Center pill and top-right "新建对话" button.
        Ui chat=new Ui();add(chat,"","抽屉页入口","android.view.View",92);
        add(chat,"","新建对话","android.view.View",92);
        add(chat,"","写下目标与时间，生成专属计划","android.widget.EditText",1416);
        Ui.Node pill=add(chat,"福利中心","","android.widget.TextView",1329);
        ok(chat.chatReady());ok(!chat.drawerOpen());ok(!chat.loading());
        ok(chat.findWelfarePill(1600)==pill);

        // Sidebar drawer open.
        Ui drawer=new Ui();add(drawer,"","搜索","android.view.View",80);
        add(drawer,"福利中心","","android.widget.TextView",367);
        ok(drawer.drawerOpen());ok(!drawer.chatReady());ok(drawer.findWelfarePill(1600)==null);

        // Loading skeleton.
        Ui loading=new Ui();add(loading,"skeleton","","android.view.View",100);
        ok(loading.loading());ok(!loading.chatReady());

        // Scrolled Welfare Center (top "兑换商城" scrolled off, still recognized).
        Ui scrolled=new Ui();
        add(scrolled,"每日任务","","android.widget.TextView",400);
        add(scrolled,"当日凌晨0点更新任务","","android.widget.TextView",450);
        add(scrolled,"使用写作能力生成结果，已完成 (1/3)","","android.widget.TextView",700);
        ok(scrolled.welfare());ok(!scrolled.atWelfareTop());
        ok(scrolled.hasTaskMarker("writing"));
        ok(!scrolled.hasTaskMarker("photo_edit"));
        int[] wp=scrolled.progressForId("writing");
        ok(wp!=null&&wp[0]==1&&wp[1]==3);

        // Daily "去提问" does not collide with Fun cards "去提问".
        Ui top=new Ui();
        add(top,"每日问元宝得积分","","android.widget.TextView",360);
        Ui.Node dailyBtn=add(top,"去提问","","android.widget.TextView",370);
        add(top,"趣问元宝得积分","","android.widget.TextView",800);
        add(top,"去提问","","android.widget.TextView",1050);
        add(top,"去提问","","android.widget.TextView",1050);
        ok(top.findDailyAskButton()==dailyBtn);
        ok(top.find("去提问",false)!=null); // Never throws on multiple matches.

        // Node refresh picks nearest match when moved.
        Ui old=new Ui();Ui.Node button=add(old,"福利中心","","android.widget.TextView",367);
        Ui moved=new Ui();Ui.Node fresh=add(moved,"福利中心","","android.widget.TextView",410);
        add(moved,"福利中心","","android.widget.TextView",900);
        ok(moved.current(button)==fresh);
        Ui missing=new Ui();add(missing,"兑换商城","","android.widget.TextView",367);
        ok(missing.current(button)==null);

        // Reward close button detection by UI node.
        Ui reward=new Ui();
        add(reward,"恭喜获得 1500积分","","android.widget.TextView",700);
        Ui.Node close=add(reward,"关闭","","android.widget.Button",1200);
        ok(reward.findRewardCloseButton()==close);

        // Same-template detail page send button (bottommost rightmost clickable Button).
        Ui tpl=new Ui();
        Ui.Node expand=new Ui.Node();expand.text="";expand.desc="";expand.cls="android.widget.Button";expand.enabled=expand.visible=expand.clickable=true;
        expand.rect=new Rect(574,1278,670,1374);tpl.nodes.add(expand);
        Ui.Node tplSend=new Ui.Node();tplSend.text="";tplSend.desc="";tplSend.cls="android.widget.Button";tplSend.enabled=tplSend.visible=tplSend.clickable=true;
        tplSend.rect=new Rect(574,1468,670,1552);tpl.nodes.add(tplSend);
        ok(tpl.findTemplateSendButton(720,1600)==tplSend);

        // Same-template welfare marker & progress.
        Ui tplWelfare=new Ui();
        add(tplWelfare,"做同款模版得积分","","android.widget.TextView",600);
        add(tplWelfare,"试试大家都在玩的模版，已完成 (1/3)","","android.widget.TextView",660);
        ok(tplWelfare.welfare());
        ok(tplWelfare.hasTaskMarker("same_template"));
        int[] tp=tplWelfare.progressForId("same_template");
        ok(tp!=null&&tp[0]==1&&tp[1]==3);

        // Stable page fingerprint ignores ticking countdown timers.
        Ui t1=new Ui();add(t1,"距结束还有 04:12:24","","android.widget.TextView",300);
        Ui t2=new Ui();add(t2,"距结束还有 04:12:23","","android.widget.TextView",300);
        ok(t1.stableDescribe().equals(t2.stableDescribe()));

        // ContentDescription-only WebView nodes (newer Android 14/15 Chromium WebView).
        Ui descOnly=new Ui();
        add(descOnly,"","每日问元宝得积分","android.view.View",300);
        add(descOnly,"","今日已完成","android.view.View",310);
        add(descOnly,"","试试大家都在玩的模版，已完成 (2/3)","android.view.View",620);
        ok(descOnly.dailyCompleted());
        int[] dp=descOnly.progressForId("same_template");
        ok(dp!=null&&dp[0]==2&&dp[1]==3);

        System.out.println(checks+" UI self-healing & skill-discovery checks passed");
    }
}

import local.yuanbao.helper.Accounts;
import local.yuanbao.helper.MallCatalog;
import local.yuanbao.helper.Rules;
import local.yuanbao.helper.Updater;
import java.util.*;

public class RulesTest {
    static int checks;
    static void ok(boolean b){checks++;if(!b)throw new AssertionError("Check "+checks);}
    static Calendar date(int y,int month,int day,int h,int min,String zone){Calendar c=Calendar.getInstance(TimeZone.getTimeZone(zone));c.clear();c.set(y,month-1,day,h,min);return c;}
    public static void main(String[] args){
        Calendar now=date(2026,12,2,8,59,"Asia/Shanghai");Calendar next=(Calendar)now.clone();next.setTimeInMillis(Rules.next(now,9,0));
        ok(next.get(Calendar.DAY_OF_MONTH)==2&&next.get(Calendar.HOUR_OF_DAY)==9);
        now=date(2026,12,2,9,0,"Asia/Shanghai");next.setTimeInMillis(Rules.next(now,9,0));ok(next.get(Calendar.DAY_OF_MONTH)==3);
        now=date(2026,12,31,23,59,"Asia/Shanghai");next.setTimeInMillis(Rules.next(now,9,0));ok(next.get(Calendar.YEAR)==2027&&next.get(Calendar.DAY_OF_MONTH)==1);
        now=date(2026,3,7,10,0,"America/New_York");next.setTimeZone(now.getTimeZone());next.setTimeInMillis(Rules.next(now,9,0));ok(next.get(Calendar.DAY_OF_MONTH)==8&&next.get(Calendar.HOUR_OF_DAY)==9);
        ok(Rules.progress("点击查看趣味内容 ( 2 / 3 )")[0]==2);ok(Rules.progress("已完成 (3/3)")[1]==3);
        try{Rules.progress("4/3");throw new AssertionError();}catch(IllegalStateException expected){checks++;}
        try{Rules.progress("0/0");throw new AssertionError();}catch(IllegalStateException expected){checks++;}
        try{Rules.next(now,24,0);throw new AssertionError();}catch(IllegalArgumentException expected){checks++;}
        ok(Rules.normalized("点击 查看\u00a0趣味\u200b内容").equals("点击查看趣味内容"));
        ok(!Rules.sampleReady("案例演示 拍摄 请平行于纸面拍摄"));
        ok(Rules.sampleReady("案例演示图 用示例体验「拍单题」 拍摄"));
        ok(!Rules.sampleReady("用示例体验「拍整页」 拍摄"));
        ok(Rules.windowScore(4,true,false)<Rules.windowScore(1100000,false,false));
        ok(Rules.windowScore(300000,true,false)>Rules.windowScore(1100000,false,false));
        ok(Rules.windowScore(1100000,false,true)>Rules.windowScore(4,true,true));
        ok(Rules.taskProgress("使用拍题能力 拍摄题目生成结果，已完成 (2/3)")[0]==2);
        try{Rules.taskProgress("点击查看趣味内容 3/3 使用拍题能力");throw new AssertionError();}catch(IllegalStateException expected){checks++;}
        ok(Rules.cardsBelowHeading(1552,1600));
        ok(!Rules.cardsBelowHeading(896,1600));
        ok(Rules.cardsBelowHeading(1800,1920));
        ok(Rules.welfareEntry("福利中心"));
        ok(Rules.welfareEntry("返回福利中心"));
        ok(Rules.welfareEntry(" 返回\u00a0福利中心 "));
        ok(!Rules.welfareEntry("请打开福利中心后重试"));
        ok(Rules.isVideoTemplate("使用本轮输入图生成“我的风格小票”模版视频，调用code-to-video技能对应模板生成"));
        ok(!Rules.isVideoTemplate("粉紫蜡笔旅途 把上传照片转化成一种可爱混乱的儿童蜡笔涂鸦插画风格"));
        // v0.6.0 points, binding, mall catalog & greeting checks
        ok(Rules.parsePoints("我的积分: 51500")==51500);
        ok(Rules.parsePoints("我的积分：21,500")==21500);
        ok(Rules.parsePoints("10000")==10000);
        ok(Rules.parsePoints("兑换商城")==-1);
        ok(!Rules.needsBinding("奖励已绑定QQ账号：测试号 立即使用"));
        ok(Rules.needsBinding("请先绑定QQ账号后再使用"));
        ok(Rules.needsBinding("去绑定手机号"));
        ok(Rules.isRedeemUnavailable("紧急补货中"));
        ok(Rules.isRedeemUnavailable("已达上限"));
        ok(!Rules.isRedeemUnavailable("兑换"));
        List<MallCatalog.Item> sorted=MallCatalog.sortedForRedeem(Arrays.asList("QQ超级会员3天卡","QQ超级会员1天卡","腾讯视频VIP月卡"));
        ok(sorted.size()==3&&sorted.get(0).cost==10000&&sorted.get(1).cost==30000&&sorted.get(2).cost==250000);
        ok(MallCatalog.search("喜马拉雅").size()==5);
        ok(MallCatalog.search("话费").size()==4);
        ok(MallCatalog.ITEMS.length==38);
        ok(MallCatalog.greetingForHour(2).equals("凌晨好")&&MallCatalog.greetingForHour(9).equals("早上好")&&MallCatalog.greetingForHour(12).equals("中午好")&&MallCatalog.greetingForHour(15).equals("下午好")&&MallCatalog.greetingForHour(21).equals("晚上好"));
        // v0.7.0 dual-account max-2-slots enforcement checks
        Map<String,String> nicks=new HashMap<>();
        ok(Accounts.canAcceptAccount(Collections.emptyList(),nicks,Accounts.WX,"A"));
        nicks.put(Accounts.WX,"A");
        ok(Accounts.canAcceptAccount(Collections.singletonList(Accounts.WX),nicks,Accounts.QQ,"B"));
        nicks.put(Accounts.QQ,"B");
        ok(Accounts.canAcceptAccount(Arrays.asList(Accounts.WX,Accounts.QQ),nicks,Accounts.WX,"A"));
        ok(!Accounts.canAcceptAccount(Arrays.asList(Accounts.WX,Accounts.QQ),nicks,Accounts.QQ,"C"));
        ok(Accounts.otherId(Accounts.WX).equals(Accounts.QQ)&&Accounts.otherId(Accounts.QQ).equals(Accounts.WX));
        ok(Rules.isSingleSectionClaimed("趣问元宝得积分 已领取 点击查看趣味内容"));
        ok(Rules.isSingleSectionClaimed("做同款模版得积分 已领取 试试大家都在玩的模版"));
        ok(!Rules.isSingleSectionClaimed("趣问元宝得积分 点击查看趣味内容"));
        ok(!Rules.isSingleSectionClaimed("每日问元宝 趣问元宝得积分 已领取 使用写作能力 使用P图能力"));
        ok(Updater.isNewer("v0.9.1","0.9.0"));
        ok(Updater.isNewer("v1.0.0","0.9.9"));
        ok(Updater.isNewer("v1.0.60","1.0.51"));
        ok(!Updater.isNewer("v0.9.0","0.9.0"));
        ok(!Updater.isNewer("v0.8.9","0.9.0"));
        ok(Rules.countTaskSections("试试大家都在玩的模版 做同款 去拍题 拍摄题目生成结果")==2);
        ok(Rules.countTaskSections("去写作 使用写作能力 去拍题 拍摄题目生成结果 去P图 趣问元宝 做同款 签到提醒")==6);
        ok(Rules.countTaskSections("去P图 使用P图能力生成结果")==1);
        ok(!Rules.isSingleSectionClaimed("去写作 拍摄题目生成结果 已领取"));
        try{Rules.taskProgress("使用写作能力生成结果 拍摄题目生成结果 (2/3)");throw new AssertionError();}
        catch(IllegalStateException expected){checks++;}
        ok(Rules.progressOrNull("999999999999999999/3")==null);
        ok(Rules.progressOrNull("2/999999999999999999")==null);
        // Growth Center (2.97.0) naming & daily-title boundary checks
        ok(Rules.welfareEntry("成长中心"));
        ok(Rules.welfareEntry("返回成长中心"));
        ok(Rules.welfareEntry(" 返回\u00a0成长中心 "));
        ok(!Rules.welfareEntry("请打开成长中心后重试"));
        ok(Rules.matchesDailyTitle("问元宝得积分"));
        ok(!Rules.matchesDailyTitle("趣问元宝得积分"));
        ok(Rules.countTaskSections("问元宝得积分")==1);
        ok(Rules.countTaskSections("趣问元宝得积分 点击查看趣味内容 (0/2)")==1);
        ok(Rules.countTaskSections("问元宝得积分 趣问元宝得积分")==2);
        ok(Rules.isSingleSectionClaimed("趣问元宝得积分 已领取"));
        System.out.println(checks+" schedule/progress checks passed");
    }
}

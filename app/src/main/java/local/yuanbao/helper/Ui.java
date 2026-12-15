package local.yuanbao.helper;

import android.graphics.Rect;
import android.view.accessibility.*;
import java.util.*;

final class Ui {
    static class Node {
        String text,desc,cls,id;boolean enabled,clickable,visible,hint,password,focused;Rect rect=new Rect();Node parent;
        List<Node> children=new ArrayList<>();
        boolean shown(){return enabled&&visible&&rect.width()>0&&rect.height()>0&&rect.left>=0&&rect.top>=0;}
        boolean onScreen(int screenWidth,int screenHeight){
            return shown()&&rect.centerX()>2&&rect.centerX()<screenWidth-2&&rect.centerY()>2&&rect.centerY()<screenHeight-2;
        }
        String brief(){
            String lbl=!text.isEmpty()?text:desc;
            if(lbl.length()>16)lbl=lbl.substring(0,16)+"…";
            return (lbl.isEmpty()?cls:lbl)+"["+rect.centerX()+","+rect.centerY()+"]";
        }
    }
    List<Node> nodes=new ArrayList<>();
    static String value(CharSequence c){return c==null?"":c.toString();}
    static Ui read(TaskService service)throws Exception{
        return service.onMain(()->{
            AccessibilityNodeInfo root=targetRoot(service);
            if(root==null)return null;
            root.refresh();Ui ui=new Ui();ui.copy(root,null,0);root.recycle();return ui;
        });
    }
    static Ui readAnyActive(TaskService service)throws Exception{
        return service.onMain(()->{
            AccessibilityNodeInfo root=service.getRootInActiveWindow();
            if(root==null)return null;
            root.refresh();Ui ui=new Ui();ui.copy(root,null,0);root.recycle();return ui;
        });
    }
    static String activePackage(TaskService service)throws Exception{
        return service.onMain(()->{
            AccessibilityNodeInfo root=service.getRootInActiveWindow();
            if(root==null)return "";
            try{return value(root.getPackageName());}finally{root.recycle();}
        });
    }
    static AccessibilityNodeInfo targetRoot(TaskService service){
        AccessibilityNodeInfo best=null;long score=-1;
        for(AccessibilityWindowInfo w:service.getWindows()){
            AccessibilityNodeInfo r=w.getRoot();if(r==null)continue;
            Rect b=new Rect();w.getBoundsInScreen(b);long a=(long)b.width()*b.height();
            if(w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION&&!Engine.TARGET.equals(value(r.getPackageName()))&&w.isActive()&&a>100000){
                r.recycle();if(best!=null)best.recycle();return null;
            }
            long candidate=Rules.windowScore(a,w.isActive(),w.isFocused());
            if(Engine.TARGET.equals(value(r.getPackageName()))&&candidate>score){if(best!=null)best.recycle();best=r;score=candidate;}
            else r.recycle();
        }
        if(best==null){best=service.getRootInActiveWindow();if(best!=null&&!Engine.TARGET.equals(value(best.getPackageName()))){best.recycle();best=null;}}
        return best;
    }
    void copy(AccessibilityNodeInfo info,Node parent,int depth){
        if(depth>65||nodes.size()>5000)return;
        Node n=new Node();n.text=value(info.getText());n.desc=value(info.getContentDescription());
        n.cls=value(info.getClassName());n.id=info.getViewIdResourceName();n.parent=parent;
        n.focused=info.isFocused();n.hint=info.isShowingHintText();n.password=info.isPassword();
        n.enabled=info.isEnabled();n.clickable=info.isClickable();n.visible=info.isVisibleToUser();info.getBoundsInScreen(n.rect);
        nodes.add(n);if(parent!=null)parent.children.add(n);
        for(int i=0;i<info.getChildCount();i++){AccessibilityNodeInfo child=info.getChild(i);if(child!=null){copy(child,n,depth+1);child.recycle();}}
    }
    boolean has(String text){
        String key=Rules.normalized(text);
        for(Node n:nodes)if(n.shown()&&(Rules.normalized(n.text).equals(key)||Rules.normalized(n.desc).equals(key)))return true;
        return false;
    }
    String describe(){
        LinkedHashSet<String> labels=new LinkedHashSet<>();int length=0;
        for(Node n:nodes)if(n.shown()){
            String s=Rules.normalized(n.text.isEmpty()?n.desc:n.text);
            if(s.isEmpty()||s.length()>45||!labels.add(s))continue;
            length+=s.length();if(labels.size()>=12||length>=180)break;
        }
        return labels.isEmpty()?"无可读控件（节点数="+nodes.size()+"）":String.join(" / ",labels);
    }
    /** Stable page fingerprint for scroll-bottom detection, ignoring live countdown timers. */
    String stableDescribe(){
        return describe().replaceAll("\\d{1,2}:\\d{2}:\\d{2}","<T>");
    }
    boolean contains(String text){
        String key=Rules.normalized(text);
        for(Node n:nodes)if(n.shown()&&(Rules.normalized(n.text).contains(key)||Rules.normalized(n.desc).contains(key)))return true;
        return false;
    }
    boolean containsAny(String... keys){
        for(String k:keys)if(contains(k))return true;
        return false;
    }
    List<Node> findAll(String text,boolean desc){
        String key=Rules.normalized(text);
        LinkedHashMap<String,Node> matches=new LinkedHashMap<>();
        for(Node n:nodes)if(n.shown()&&Rules.normalized(desc?n.desc:n.text).equals(key)){
            matches.put(n.rect.toShortString(),n);
        }
        List<Node> list=new ArrayList<>(matches.values());
        Collections.sort(list,(a,b)->{
            int clk=Boolean.compare(b.clickable,a.clickable);
            if(clk!=0)return clk;
            int top=Integer.compare(a.rect.top,b.rect.top);
            return top!=0?top:Integer.compare(a.rect.left,b.rect.left);
        });
        return list;
    }
    Node find(String text,boolean desc){
        List<Node> list=findAll(text,desc);
        return list.isEmpty()?null:list.get(0);
    }
    Node either(String text){
        Node n=find(text,false);
        return n!=null?n:find(text,true);
    }
    Node findContains(String keyword){
        String key=Rules.normalized(keyword);
        Node best=null;
        for(Node n:nodes){
            if(!n.shown())continue;
            if(Rules.normalized(n.text).contains(key)||Rules.normalized(n.desc).contains(key)){
                if(best==null||(n.clickable&&!best.clickable)||n.rect.top<best.rect.top)best=n;
            }
        }
        return best;
    }
    Node findTemplateSendButton(int screenWidth,int screenHeight){
        Node best=null;
        int minLeft=(int)(screenWidth*0.65f);
        int minTop=(int)(screenHeight*0.75f);
        for(Node n:nodes){
            if(!n.shown()||!n.clickable)continue;
            if(!"android.widget.Button".equals(n.cls))continue;
            if(n.rect.left>=minLeft&&n.rect.top>=minTop){
                if(best==null||n.rect.bottom>best.rect.bottom||(n.rect.bottom==best.rect.bottom&&n.rect.right>best.rect.right)){
                    best=n;
                }
            }
        }
        return best;
    }
    String templateTitle(int screenHeight){
        int maxTop=(int)(screenHeight*0.18f);
        Node best=null;
        for(Node n:nodes){
            if(!n.shown()||n.rect.top>maxTop)continue;
            String t=n.text.trim();
            if(t.isEmpty()||t.equals("返回")||t.equals("分享")||t.equals("图1")||t.length()>30)continue;
            if(best==null||n.rect.top<best.rect.top)best=n;
        }
        return best!=null?best.text.trim():"";
    }
    String templatePromptText(int screenHeight){
        int minTop=(int)(screenHeight*0.55f);
        StringBuilder sb=new StringBuilder();
        for(Node n:nodes){
            if(!n.shown()||n.rect.top<minTop)continue;
            String t=n.text.trim();
            if(!t.isEmpty()&&!t.equals("图1")&&!t.equals("图2")){
                if(sb.length()>0)sb.append(' ');
                sb.append(t);
            }
            String d=n.desc.trim();
            if(!d.isEmpty()&&!d.equals(t)&&!d.equals("图1")&&!d.equals("图2")){
                if(sb.length()>0)sb.append(' ');
                sb.append(d);
            }
        }
        return sb.toString();
    }
    Node findWelfarePill(int screenHeight){
        if(drawerOpen())return null;
        int minTop=(int)(screenHeight*0.5f);
        Node best=null;
        for(Node n:nodes){
            if(!n.shown()||n.rect.top<minTop)continue;
            if(Rules.normalized(n.text).equals("福利中心")||Rules.normalized(n.desc).equals("福利中心")){
                if(best==null||n.rect.width()>best.rect.width())best=n;
            }
        }
        return best;
    }
    Node findSidebarWelfareEntry(int screenWidth,int screenHeight){
        LinkedHashMap<String,Node> uniq=new LinkedHashMap<>();
        for(Node n:findAll("福利中心",false))uniq.put(n.rect.toShortString(),n);
        for(Node n:findAll("福利中心",true))uniq.putIfAbsent(n.rect.toShortString(),n);
        Node best=null;
        for(Node n:uniq.values()){
            if(!n.onScreen(screenWidth,screenHeight))continue;
            if(n.rect.centerX()<screenWidth*0.80f&&n.rect.top<screenHeight*0.78f){
                if(best==null||(n.clickable&&!best.clickable)||(n.clickable==best.clickable&&n.rect.top<best.rect.top))best=n;
            }
        }
        if(best!=null)return best;
        for(Node n:uniq.values()){
            if(!n.onScreen(screenWidth,screenHeight))continue;
            if(best==null||(n.clickable&&!best.clickable)||(n.clickable==best.clickable&&n.rect.top<best.rect.top))best=n;
        }
        return best!=null?best:either("福利中心");
    }
    Node findDailyAskButton(){return findDailyAskButton(0,0);}
    Node findDailyAskButton(int screenWidth,int screenHeight){
        int dailyY=-1,funY=Integer.MAX_VALUE;
        for(Node n:nodes){
            if(!n.shown())continue;
            String t=Rules.normalized(n.text+" "+n.desc);
            if((t.contains("每日问元宝")||t.contains("签到提醒")||t.contains("距本轮结束还有"))&&(dailyY<0||n.rect.top<dailyY))dailyY=n.rect.top;
            if((t.contains("趣问元宝")||t.contains("点击查看趣味内容")||t.contains("做同款模版")||t.contains("试试大家都在玩的模版"))&&n.rect.top<funY)funY=n.rect.top;
        }
        if(dailyY<0)return null;
        LinkedHashMap<String,Node> uniq=new LinkedHashMap<>();
        for(Node n:findAll("去提问",false))uniq.put(n.rect.toShortString(),n);
        for(Node n:findAll("去提问",true))uniq.putIfAbsent(n.rect.toShortString(),n);
        int maxDist=funY<Integer.MAX_VALUE?Math.max(500,funY-dailyY):900;
        boolean checkBounds=screenWidth>0&&screenHeight>0;
        Node best=null;
        for(Node n:uniq.values()){
            if(n.rect.top>=funY || Math.abs(n.rect.centerY()-dailyY)>=maxDist)continue;
            // Only the unbounded overload may return a scroll hint or progress marker.
            if(checkBounds && (!n.onScreen(screenWidth,screenHeight)
                    || n.rect.top<screenHeight*.08f || n.rect.bottom>screenHeight*.94f))continue;
            if(best==null || preferDailyAsk(n,best,dailyY))best=n;
        }
        return best;
    }
    private static boolean preferDailyAsk(Node n,Node best,int dailyY){
        Rect a=n.rect,b=best.rect;
        // WebViews often expose a clickable row and a non-clickable label inside it.
        if(a.left>=b.left && a.right<=b.right && a.centerY()>=b.top && a.centerY()<b.bottom
                && a.width()<b.width())return true;
        if(b.left>=a.left && b.right<=a.right && b.centerY()>=a.top && b.centerY()<a.bottom
                && b.width()<a.width())return false;
        int delta=Math.abs(a.centerY()-dailyY)-Math.abs(b.centerY()-dailyY);
        if(Math.abs(delta)>40)return delta<0;
        if(a.width()!=b.width())return a.width()<b.width();
        return n.clickable && !best.clickable;
    }
    Node dailyChatComposer(){
        return !welfare() && !mallPage() && chatReady()?composer():null;
    }
    boolean dailyCompleted(){
        int dailyY=-1,funY=Integer.MAX_VALUE;
        for(Node n:nodes){
            if(!n.shown())continue;
            String t=Rules.normalized(n.text+" "+n.desc);
            if((t.contains("每日问元宝")||t.contains("签到提醒")||t.contains("距本轮结束还有"))&&(dailyY<0||n.rect.top<dailyY))dailyY=n.rect.top;
            if((t.contains("趣问元宝")||t.contains("点击查看趣味内容")||t.contains("做同款模版")||t.contains("试试大家都在玩的模版"))&&n.rect.top<funY)funY=n.rect.top;
        }
        for(Node n:nodes){
            if(!n.shown())continue;
            if(Rules.normalized(n.text).equals("今日已完成")||Rules.normalized(n.desc).equals("今日已完成")){
                if(dailyY<0||n.rect.top<funY)return true;
            }
        }
        return false;
    }
    boolean minePage(){
        return has("返回")&&(either("用户头像")!=null||contains("个人主页"));
    }
    boolean hasDrawerId(){
        for(Node n:nodes)if(n.shown()&&n.id!=null&&(n.id.endsWith(":id/cv_drawer_container")||n.id.endsWith(":id/cv_drawer")))return true;
        return false;
    }
    boolean drawerOpen(){
        if(minePage())return false;
        if(hasDrawerId())return true;
        return either("福利中心")!=null
            &&(either("创建分组")!=null||either("成果空间")!=null||either("批量操作")!=null||(either("搜索")!=null&&either("抽屉页入口")==null));
    }
    boolean visitorHome(){
        if(contains("登录即可体验更多功能"))return true;
        for(Node n:nodes)if(n.shown()&&n.id!=null&&(n.id.endsWith(":id/visitor_login_button")||n.id.endsWith(":id/tv_visitor_login_tips")))return true;
        String nick=homeGreetingNickname();
        return nick.startsWith("用户")&&has("登录");
    }
    boolean photoEditor(){
        return has("智能P图")&&(has("精选")||contains("小番茄")||contains("胶片柔光")||contains("柔光特效")||contains("清透阳光"));
    }
    boolean writingMode(){
        return contains("选择写作类型")||(has("AI写作")&&!welfare());
    }
    boolean chatReady(){
        if(drawerOpen()||minePage()||visitorHome()||loginPage()||photoEditor()||either("抽屉页入口")==null)return false;
        for(Node n:nodes)if(n.shown()&&n.cls.equals("android.widget.EditText"))return true;
        return false;
    }
    boolean loading(){return contains("skeleton")&&!welfare()&&!chatReady()&&!drawerOpen();}
    Node current(Node previous){
        if(previous==null)return null;
        Node best=null;long bestDist=Long.MAX_VALUE;
        for(Node n:nodes){
            if(!n.shown()||!n.cls.equals(previous.cls))continue;
            if(!n.text.equals(previous.text)||!n.desc.equals(previous.desc))continue;
            if(previous.id!=null&&!previous.id.equals(n.id))continue;
            if(n.rect.equals(previous.rect))return n;
            long dx=n.rect.centerX()-previous.rect.centerX();
            long dy=n.rect.centerY()-previous.rect.centerY();
            long dist=dx*dx+dy*dy;
            if(dist<bestDist){best=n;bestDist=dist;}
        }
        return best;
    }
    boolean sampleReady(){
        StringBuilder labels=new StringBuilder();
        for(Node n:nodes)if(n.shown())labels.append(n.text).append(' ').append(n.desc).append(' ');
        return Rules.sampleReady(labels.toString());
    }
    boolean welfare(){
        if(drawerOpen()||mallPage()||orderDetailPage())return false;
        return contains("当日凌晨0点更新任务")
            ||contains("每日问元宝")
            ||contains("做同款模版得积分")
            ||contains("试试大家都在玩的模版")
            ||contains("趣问元宝")
            ||contains("点击查看趣味内容")
            ||contains("使用写作能力生成结果")
            ||contains("拍摄题目生成结果")
            ||contains("使用P图能力生成结果")
            ||(has("兑换商城")&&has("奖品记录")&&contains("规则"));
    }
    // The daily sign-in card can be visible while the wallet is still above the viewport.
    Node mallEntry(int height){
        Node best=null;
        for(Node n:nodes){
            if(!n.shown() || n.rect.centerY()>=height)continue;
            String t=Rules.normalized(n.text),d=Rules.normalized(n.desc);
            if(t.equals("兑换商城") || d.equals("兑换商城"))return n;
            if((t.contains("兑换商城") || d.contains("兑换商城")) &&
                (best==null || (n.clickable && !best.clickable)))best=n;
        }
        return best;
    }
    boolean atWelfareTop(){
        return contains("每日问元宝")||contains("签到提醒");
    }
    boolean camera(){return contains("案例演示")||contains("请平行于纸面拍摄")||contains("点击照亮")||sampleReady();}
    boolean hasRewardPopupText(){
        if(camera()||welfare()||mallPage()||has("去使用")||has("立即兑换"))return false;
        for(Node n:nodes){
            if(!n.shown())continue;
            String t=Rules.normalized(n.text);
            if(t.matches(".*\\d+积分.*")||t.contains("恭喜获得")||t.contains("恭喜完成")||t.contains("领取成功")||t.contains("签到成功")){
                return true;
            }
        }
        return false;
    }
    Node findRewardCloseButton(){
        if(camera()||has("去使用")||has("立即兑换"))return null;
        if((contains("新版本")&&contains("立即更新"))||contains("新功能")||contains("青少年模式")||contains("未成年人模式")||contains("无水印保存功能")||contains("产物挪到这里")){
            for(String label:new String[]{"暂不更新","以后再说","下次再说","我知道了","知道了","跳过","关闭","取消","close"}){
                Node btn=either(label);
                if(btn!=null)return btn;
            }
        }
        boolean inWelfareOrMall=welfare()||mallPage();
        boolean hasRewardText=false;
        for(Node n:nodes){
            if(!n.shown())continue;
            String t=Rules.normalized(n.text);
            if(t.contains("恭喜获得")||t.contains("恭喜完成")||t.contains("签到成功")||t.contains("领取成功")||t.contains("开心收下")){
                hasRewardText=true;break;
            }
            if(!inWelfareOrMall&&(t.matches(".*\\d+积分.*")||t.contains("任务完成"))){
                hasRewardText=true;break;
            }
        }
        if(!hasRewardText)return null;
        for(String label:new String[]{"close","关闭","开心收下","我知道了","知道了","收下"}){
            Node btn=either(label);
            if(btn!=null)return btn;
        }
        return null;
    }
    boolean hasTaskMarker(String id){
        return containsAny(Rules.markersFor(id));
    }
    Node section(String anchor){
        List<Node> matches=new ArrayList<>();
        String key=Rules.normalized(anchor);
        for(Node n:nodes)if(n.shown()&&(Rules.normalized(n.text).contains(key)||Rules.normalized(n.desc).contains(key)))matches.add(n);
        List<Node> roots=new ArrayList<>();
        for(Node n:matches){Node p=n.parent;while(p!=null&&!matches.contains(p))p=p.parent;if(p==null)roots.add(n);}
        if(roots.isEmpty()||roots.get(0).parent==null)return null;
        return roots.get(0).parent;
    }
    static String texts(Node n){
        StringBuilder b=new StringBuilder();
        if(!n.text.isEmpty())b.append(n.text);
        if(!n.desc.isEmpty()&&!n.desc.equals(n.text)){if(b.length()>0)b.append(' ');b.append(n.desc);}
        for(Node c:n.children){
            String ct=texts(c);
            if(!ct.isEmpty()){if(b.length()>0)b.append(' ');b.append(ct);}
        }
        return b.toString();
    }
    int[] progressForId(String id){
        if("daily".equals(id)){
            if(dailyCompleted())return new int[]{1,1};
            if(findDailyAskButton()!=null)return new int[]{0,1};
            return null;
        }
        for(String marker:Rules.markersFor(id)){
            List<int[]> values=counterValues(Rules.normalized(marker));
            if(!values.isEmpty())return values.get(0);
        }
        // Single-shot tasks (e.g. same_template / fun without "(0/3)") show a gray "已领取" badge once done.
        for(String marker:Rules.markersFor(id)){
            if(hasClaimedBadgeNear(Rules.normalized(marker)))return new int[]{1,1};
        }
        return null;
    }
    private boolean hasClaimedBadgeNear(String key){
        for(Node n:nodes){
            if(!n.shown())continue;
            if(!Rules.normalized(n.text).contains(key)&&!Rules.normalized(n.desc).contains(key))continue;
            Node p=n;
            for(int level=0;p!=null&&level<5;level++,p=p.parent){
                String block=texts(p);
                if(Rules.isSingleSectionClaimed(block))return true;
            }
            // Also check same horizontal row as the section heading (e.g. "趣问元宝得积分   已领取")
            for(Node sib:nodes){
                if(!sib.shown()||sib==n)continue;
                String st=Rules.normalized(sib.text.isEmpty()?sib.desc:sib.text);
                if((st.equals("已领取")||st.equals("今日已完成"))&&Math.abs(sib.rect.centerY()-n.rect.centerY())<Math.max(70,n.rect.height()*2)){
                    return true;
                }
            }
        }
        return false;
    }
    int[] progress(String anchor){
        String key=Rules.normalized(anchor);
        List<int[]> values=counterValues(key);
        if(values.isEmpty()){
            String alias=anchor.contains("拍摄题目")?"使用拍题能力":anchor.contains("写作")?"使用写作能力":anchor.contains("P图")?"使用P图能力":anchor;
            values=counterValues(Rules.normalized(alias));
        }
        if(values.isEmpty())return null;
        return values.get(0);
    }
    List<int[]> counterValues(String key){
        List<int[]> values=new ArrayList<>();
        for(Node n:nodes)if(n.shown()&&(Rules.normalized(n.text).contains(key)||Rules.normalized(n.desc).contains(key))){
            Node p=n;for(int level=0;p!=null&&level<6;level++,p=p.parent){
                try{values.add(Rules.taskProgress(texts(p)));break;}catch(IllegalStateException ignored){}
            }
        }
        return values;
    }
    static boolean inside(Node n,Node parent){if(parent==null)return false;for(Node p=n;p!=null;p=p.parent)if(p==parent)return true;return false;}
    static class MallCardMatch {
        boolean found;
        String actionText="";
        Node actionNode;
    }
    boolean mallPage(){
        if(drawerOpen()||orderDetailPage())return false;
        if(has("兑换商城")&&(contains("全部商品")||contains("我的积分")||contains("回到顶部")||contains("音频权益")||contains("社交权益")||contains("每天限兑换")||contains("限兑换")))return true;
        return contains("我的积分")||contains("回到顶部")||contains("每天限兑换")||contains("每14天限兑换")||contains("每30天限兑换");
    }
    boolean orderDetailPage(){
        return contains("订单详情")||contains("商品金额")||has("立即使用")||has("待使用")||has("已使用");
    }
    boolean orderNeedsBinding(){
        StringBuilder sb=new StringBuilder();
        for(Node n:nodes){
            if(!n.shown())continue;
            if(!n.text.isEmpty())sb.append(n.text).append(' ');
            if(!n.desc.isEmpty()&&!n.desc.equals(n.text))sb.append(n.desc).append(' ');
        }
        return Rules.needsBinding(sb.toString());
    }
    boolean orderUsed(){
        return has("已使用")&&!has("待使用")&&!has("立即使用");
    }
    int readPoints(int screenHeight){
        int maxTop=(int)(screenHeight*0.30f);
        // 1. Prefer explicit "我的积分: NNNNN" text in sticky top bar.
        for(Node n:nodes){
            if(!n.shown()||n.rect.top>maxTop)continue;
            String t=n.text+" "+n.desc;
            if(t.contains("我的积分")){
                int v=Rules.parsePoints(t);
                if(v>=0)return v;
                if(n.parent!=null){
                    int pv=Rules.parsePoints(texts(n.parent));
                    if(pv>=0)return pv;
                }
            }
        }
        // 2. Fallback: standalone points integer near top bar only when header context is visible.
        if(!(atWelfareTop()||(has("兑换商城")&&has("奖品记录"))||(mallPage()&&(contains("全部商品")||contains("我的积分")))))return -1;
        int best=-1;
        int bestTop=Integer.MAX_VALUE;
        for(Node n:nodes){
            if(!n.shown()||n.rect.top>maxTop||n.rect.top<Math.round(screenHeight*0.04f))continue;
            String raw=Rules.normalized(n.text.isEmpty()?n.desc:n.text);
            if(raw.matches("\\d{3,8}")){
                int v=Rules.parsePoints(raw);
                if(v>=0&&n.rect.top<bestTop){best=v;bestTop=n.rect.top;}
            }
        }
        return best;
    }
    MallCardMatch findMallCard(String itemName,int screenWidth,int screenHeight){
        MallCardMatch res=new MallCardMatch();
        String key=Rules.normalized(itemName);
        if(key.isEmpty())return res;
        Node title=null;
        boolean titleExact=false;
        long titleArea=Long.MAX_VALUE;
        for(Node n:nodes){
            if(!n.shown())continue;
            String nt=Rules.normalized(n.text);
            String nd=Rules.normalized(n.desc);
            boolean exact=nt.equals(key)||nd.equals(key);
            boolean match=exact||nt.contains(key)||nd.contains(key);
            if(!match)continue;
            long area=(long)n.rect.width()*n.rect.height();
            // Prefer exact leaf text node with smallest bounding box (avoids picking outer WebView card container).
            if(title==null||(exact&&!titleExact)||(exact==titleExact&&area<titleArea)){
                title=n;titleExact=exact;titleArea=area;
            }
        }
        if(title==null)return res;
        res.found=true;
        int maxDx=(int)(screenWidth*0.28f);
        int maxDy=(int)(screenHeight*0.32f);
        int safeTop=(int)(screenHeight*0.18f);
        int safeBottom=(int)(screenHeight*0.90f);
        Node bestBtn=null;
        int bestDy=Integer.MAX_VALUE;
        for(Node n:nodes){
            if(!n.shown()||n==title)continue;
            // Must be strictly inside the on-screen clickable viewport (excludes off-screen WebView nodes & sticky top bar).
            if(n.rect.top<safeTop||n.rect.bottom>safeBottom)continue;
            String label=Rules.normalized(n.text.isEmpty()?n.desc:n.text);
            if(!label.equals("兑换")&&!Rules.isRedeemUnavailable(label))continue;
            boolean insideCard=inside(n,title);
            if(!insideCard){
                if(n.rect.centerY()<title.rect.top)continue;
                int dy=n.rect.centerY()-title.rect.centerY();
                if(dy<0||dy>maxDy)continue;
                if(Math.abs(n.rect.centerX()-title.rect.centerX())>maxDx)continue;
            }
            int dy=Math.abs(n.rect.centerY()-title.rect.centerY());
            if(dy<bestDy||(dy==bestDy&&n.clickable)){
                bestDy=dy;
                bestBtn=n;
                res.actionText=label;
            }
        }
        res.actionNode=bestBtn;
        return res;
    }
    boolean loginPage(){
        boolean hasAuthBtn=either("微信登录")!=null||either("QQ登录")!=null||either("手机登录")!=null||either("扫码登录")!=null;
        return hasAuthBtn&&(contains("服务协议")||contains("隐私政策")||contains("登录后创建全新对话")||either("扫码登录")!=null||either("手机登录")!=null);
    }
    boolean settingsPage(){
        return has("设置")&&(contains("账号设置")||contains("退出登录")||contains("关于元宝"));
    }
    boolean accountSettingsPage(){
        return has("账号设置")&&(contains("绑定账号")||has("微信")||has("QQ"));
    }
    Node findSidebarAvatar(int screenHeight){
        int minTop=(int)(screenHeight*0.65f);
        for(Node n:nodes){
            if(!n.shown()||n.rect.top<minTop)continue;
            if(Rules.normalized(n.desc).equals("头像")&&n.rect.width()>=30&&n.rect.height()>=30)return n;
        }
        return null;
    }
    String findSidebarNickname(Node avatar){
        if(avatar==null)return "";
        Node best=null;
        int bestDist=Integer.MAX_VALUE;
        for(Node n:nodes){
            if(!n.shown()||n==avatar)continue;
            String t=n.text.trim();
            if(t.isEmpty()||t.length()>28||t.equals("设置")||t.equals("元宝"))continue;
            if(n.rect.left<avatar.rect.right-20)continue;
            int dy=Math.abs(n.rect.centerY()-avatar.rect.centerY());
            if(dy<avatar.rect.height()&&dy<bestDist){best=n;bestDist=dy;}
        }
        return best!=null?best.text.trim():"";
    }
    String homeGreetingNickname(){
        for(Node n:nodes){
            if(!n.shown())continue;
            String t=n.text.trim();
            if(t.startsWith("Hi，")||t.startsWith("Hi,")){
                String nick=t.substring(3).trim();
                if(!nick.isEmpty()&&nick.length()<=28)return nick;
            }
        }
        return "";
    }
    String detectProviderInAccountSettings(){
        Node wxLabel=find("微信",false);
        if(wxLabel==null)wxLabel=find("微信",true);
        if(wxLabel!=null){
            String right=rightRowValue(wxLabel);
            if(!right.isEmpty()&&!right.contains("去绑定")&&!right.contains("未绑定"))return Accounts.WX;
            if(rowContainerBound(wxLabel,"微信"))return Accounts.WX;
        }
        Node qqLabel=find("QQ",false);
        if(qqLabel==null)qqLabel=find("QQ",true);
        if(qqLabel!=null){
            String right=rightRowValue(qqLabel);
            if(!right.isEmpty()&&!right.contains("去绑定")&&!right.contains("未绑定"))return Accounts.QQ;
            if(rowContainerBound(qqLabel,"QQ"))return Accounts.QQ;
        }
        // Fallback: scan any merged row node like "微信 见光" or "QQ 锖"
        for(Node n:nodes){
            if(!n.shown())continue;
            String t=Rules.normalized(n.text+" "+n.desc);
            if(t.isEmpty()||t.contains("去绑定")||t.contains("未绑定")||t.contains("QQ音乐")||t.contains("QQ浏览器")||t.contains("授权"))continue;
            if(t.startsWith("微信")&&t.length()>2&&t.length()<30)return Accounts.WX;
            if(t.startsWith("QQ")&&t.length()>2&&t.length()<30)return Accounts.QQ;
        }
        return "";
    }
    private boolean rowContainerBound(Node label,String key){
        Node p=label.parent;
        for(int i=0;p!=null&&i<2;i++,p=p.parent){
            String row=Rules.normalized(texts(p));
            if(row.contains("手机号")||row.contains("AppleID"))break;
            if(row.contains(key)&&!row.contains("去绑定")&&!row.contains("未绑定")&&row.length()>key.length()){
                return true;
            }
        }
        return false;
    }
    private String rightRowValue(Node label){
        for(Node n:nodes){
            if(!n.shown()||n==label)continue;
            String t=n.text.trim().isEmpty()?n.desc.trim():n.text.trim();
            if(t.isEmpty())continue;
            if(n.rect.left>label.rect.right+12&&Math.abs(n.rect.centerY()-label.rect.centerY())<Math.max(48,label.rect.height()*2)){
                return t;
            }
        }
        return "";
    }
    Node composer(){
        Node editor=null;
        for(Node n:nodes){
            if(!n.shown() || !"android.widget.EditText".equals(n.cls))continue;
            if(editor!=null || n.password)return null;
            editor=n;
        }
        return editor;
    }
    // Never treat selectable answer text as a message field, even if it advertises SET_TEXT.
    Node inputEditor(){
        Node focused=null;
        for(Node n:nodes){
            if(!n.shown()||!n.focused||!"android.widget.EditText".equals(n.cls))continue;
            if(n.password||focused!=null)return null;
            focused=n;
        }
        return focused!=null?focused:composer();
    }
    boolean inputMatches(String value){
        Node n=inputEditor();
        String key=Rules.normalized(value);
        if(n==null||key.isEmpty())return false;
        if(Rules.normalized(n.text).equals(key))return true;
        if(!n.text.isEmpty()&&!n.hint)return false;
        if(Rules.normalized(n.desc).equals(key))return true;
        for(Node c:n.children)if(c.shown()&&Rules.normalized(c.text).equals(key))return true;
        return false;
    }
    boolean hasEditorText(String value){
        String key=Rules.normalized(value);
        if(key.isEmpty())return false;
        for(Node n:nodes){
            if(!n.shown()||!"android.widget.EditText".equals(n.cls)||n.password)continue;
            if(Rules.normalized(n.text).contains(key))return true;
            if(Rules.normalized(texts(n)).contains(key))return true;
        }
        return false;
    }
    boolean effectSelected(String effect){
        return either("变为"+effect)!=null||hasEditorText(effect);
    }
    // Scoped to the IP character editor. Never select an arbitrary style or gallery item.
    static final class PhotoPlan {
        static final String[] EFFECTS={"胶片柔光","柔光特效","清透阳光"};
        static final String[] TABS={"精选","精选推荐","推荐","热门","特效","全部"};
        static final String[] PROMPTS={
            "请给这张图片增加柔和的自然光，保持主体和构图不变。",
            "请轻微提升这张图片的亮度和清晰度，保持主体和构图不变。",
            "请将这张图片的色调调得稍暖，保持主体和构图不变。"};
        final int start,w,h;
        final Set<String> visited=new HashSet<>();
        boolean scrolled;
        String effect;
        int swipeY;
        PhotoPlan(int done,int width,int height){
            start=done%EFFECTS.length;w=width;h=height;
        }
        String prompt(){return PROMPTS[start];}
        boolean hasCharacter(Ui page){
            for(Node n:page.nodes){
                if(!n.onScreen(w,h)||n.password)continue;
                if(Rules.normalized(n.text).equals("小番茄")||Rules.normalized(n.desc).equals("小番茄"))return true;
            }
            return false;
        }
        Node field(Ui page){
            if(page==null)return null;
            Node ed=page.inputEditor();
            if(ed!=null)return ed;
            Node best=null;
            for(Node n:page.nodes){
                if(!n.shown()||!"android.widget.EditText".equals(n.cls)||n.password)continue;
                if(n.rect.bottom<h/3)continue;
                if(best==null||n.rect.bottom>best.rect.bottom)best=n;
            }
            return best;
        }
        boolean hasChatChrome(Ui page){
            return page.has("发消息或按住说话...")||page.has("切换成语音输入")||page.has("切换语音")
                    ||page.has("新建对话")||page.has("拍题答疑");
        }
        boolean hasTabOrEffect(Ui page){
            for(String key:EFFECTS)if(page.has(key))return true;
            for(String key:TABS)if(page.has(key))return true;
            return false;
        }
        String sheetBlockReason(Ui page){
            if(page==null)return "page_null";
            for(String b:new String[]{"本地相册","确认支付","开通会员","立即购买","确认购买"}){
                if(page.has(b))return "has:"+b;
            }
            if(page.generating())return "generating";
            boolean overlayPhotoSheet=hasTitle(page)&&hasCharacter(page)&&!hasChatChrome(page)
                    &&(hasTabOrEffect(page)||(field(page)!=null&&!page.has("IP角色")));
            if(page.has("抽屉页入口")&&!overlayPhotoSheet)return "has:抽屉页入口";
            if(hasTitle(page))return "ok:title";
            if(page.has("IP角色"))return "has:IP角色";
            if(field(page)==null)return "editor_null";
            if(!hasCharacter(page))return "no_char";
            if(hasTabOrEffect(page))return "ok:tab_or_effect";
            return "no_tab_or_effect";
        }
        boolean hasTitle(Ui page){
            for(Node n:page.nodes){
                if(!n.visible||n.rect.width()<=0||n.rect.height()<=0)continue;
                String t=Rules.normalized(n.text),d=Rules.normalized(n.desc);
                for(String raw:new String[]{"智能P图","AI修图","智能修图"}){
                    String k=Rules.normalized(raw);
                    if(t.equalsIgnoreCase(k)||d.equalsIgnoreCase(k))return true;
                }
            }
            return false;
        }
        boolean sheet(Ui page){
            return sheetBlockReason(page).startsWith("ok:");
        }
        static String label(Node n){
            return Rules.normalized(n.text.isEmpty()?n.desc:n.text);
        }
        static boolean paid(Node n){
            for(int level=0;n!=null&&level<3;level++,n=n.parent){
                if(level>0&&n.children.size()>5)break;
                if(texts(n).matches("(?is).*(VIP|会员|收费|付费|购买|积分|解锁|订阅|¥|￥).*"))return true;
            }
            return false;
        }
        // Re-evaluate the live sheet after every tap. A tab is not evidence of a selected style.
        Node next(Ui page){
            swipeY=0;effect=null;
            if(!sheet(page))return null;
            Node editor=field(page);
            int bottom=editor==null?h:editor.rect.top;
            for(int i=0;i<EFFECTS.length;i++){
                String key=EFFECTS[(start+i)%EFFECTS.length];
                for(Node n:page.nodes){
                    if(!n.visible||!n.enabled||n.rect.top<0||n.rect.bottom>bottom||n.rect.width()<=0||n.rect.height()<=0)continue;
                    if(!Rules.normalized(n.text).equals(key)&&!Rules.normalized(n.desc).equals(key))continue;
                    if(paid(n))continue;
                    if(n.onScreen(w,h)){effect=key;return n;}
                    if(n.rect.left>w*.55f&&n.rect.left<w&&n.rect.centerY()<h)swipeY=n.rect.centerY();
                }
            }
            if(swipeY>0&&!scrolled)return null;
            for(String key:TABS){
                if(visited.contains(key))continue;
                for(Node n:page.nodes){
                    if(!n.onScreen(w,h)||n.rect.bottom>bottom||n.rect.width()>w*.65f)continue;
                    String t=Rules.normalized(n.text),d=Rules.normalized(n.desc);
                    if(t.startsWith(key)&&t.endsWith("已选中")||d.startsWith(key)&&d.endsWith("已选中")){
                        visited.add(key);break;
                    }
                    if(!t.equals(key)&&!d.equals(key))continue;
                    if(paid(n))continue;
                    visited.add(key);
                    return n;
                }
            }
            return null;
        }
        String photoText(String value){
            return Rules.normalized(value).replace("\ufffc","");
        }
        boolean promptMatches(Ui page){
            Node editor=field(page);
            if(editor==null)return false;
            String text=photoText(editor.text);
            if(text.equals(prompt()))return true;
            if(!text.isEmpty()&&!text.equals("小番茄")&&!editor.hint)return false;
            if(photoText(editor.desc).equals(prompt()))return true;
            for(Node child:editor.children){
                if(child.shown()&&!child.hint&&photoText(child.text).equals(prompt()))return true;
            }
            return false;
        }
        boolean canWrite(Ui page){
            if(!sheet(page)||!hasCharacter(page))return false;
            Node editor=field(page);
            if(editor==null||!editor.onScreen(w,h))return false;
            String text=photoText(editor.text);
            if(!text.isEmpty()&&!editor.hint&&!text.equals("小番茄")&&!text.equals(prompt()))return false;
            if(editor.hint&&!text.isEmpty()&&!text.startsWith("请输入")&&!text.startsWith("描述")&&!text.equals("小番茄")&&!text.equals(prompt()))return false;
            for(Node child:editor.children){
                String part=photoText(child.text);
                if(child.shown()&&!child.hint&&!part.isEmpty()&&!part.equals("小番茄")&&!part.equals(prompt()))return false;
            }
            return !page.contains("变为");
        }
        boolean ready(Ui page){
            if(!sheet(page)||field(page)==null)return false;
            return effect!=null?page.effectSelected(effect):
                canWrite(page)&&promptMatches(page);
        }
        Node sendButton(Ui page,float density){
            Node editor=field(page);
            if(editor==null)return null;
            Rect r=editor.rect;
            int tol=Math.round(16*density);
            Node best=null;
            int bestRank=0,bestGap=Integer.MAX_VALUE;
            for(Node n:page.nodes){
                if(!n.onScreen(w,h)||n==editor||n.rect.width()>=w*.35f||n.rect.left<r.right-tol)continue;
                // A clipped category above the editor can be farther right than the arrow.
                // Keep horizontal padding tolerance, but require real vertical alignment.
                int overlap=Math.min(r.bottom,n.rect.bottom)-Math.max(r.top,n.rect.top);
                if(overlap*2<Math.min(r.height(),n.rect.height()))continue;
                String name=Rules.normalized(texts(n));
                boolean labeled=name.equals("发送")||name.equals("发送消息")||name.equals("生成")||name.equals("发送指令");
                boolean button="android.widget.Button".equals(n.cls);
                if(!labeled&&(!name.isEmpty()||(!button&&!n.clickable)))continue;
                int rank=labeled?3:button?2:1;
                int gap=Math.abs(n.rect.left-r.right);
                if(rank>bestRank||(rank==bestRank&&gap<bestGap)){
                    best=n;bestRank=rank;bestGap=gap;
                }
            }
            return best;
        }
        String diagnostic(Ui page){
            if(page==null)return "无窗口";
            int edCount=0;
            for(Node n:page.nodes)if(n.visible&&"android.widget.EditText".equals(n.cls))edCount++;
            StringBuilder s=new StringBuilder("修图页="+sheet(page)+"("+sheetBlockReason(page)+"), 角色="+hasCharacter(page)+", ed="+edCount+", 已查="+visited);
            int count=0;
            for(int i=page.nodes.size()-1;i>=0&&count<16;i--){
                Node n=page.nodes.get(i);
                if(!n.visible||n.rect.bottom<h/3||n.password)continue;
                String t=label(n);
                boolean known=Arrays.asList(TABS).contains(t)||Arrays.asList(EFFECTS).contains(t);
                if(!known&&!n.clickable&&!"android.widget.EditText".equals(n.cls))continue;
                s.append(" / ").append(n.cls.substring(n.cls.lastIndexOf('.')+1))
                    .append(n.text.isEmpty()?":desc=":":text=").append(known?t:(t.isEmpty()?"空":"其他"))
                    .append(n.rect.toShortString());
                count++;
            }
            return s.toString();
        }
    }

    Node findChatSendButton(int screenWidth,int screenHeight){
        for(String label:new String[]{"发送消息","发送"}){
            Node n=find(label,true);
            if(n!=null)return n;
            n=find(label,false);
            if(n!=null)return n;
        }
        int minTop=(int)(screenHeight*0.42f);
        for(Node n:nodes){
            if(!n.shown()||!n.clickable||n.rect.top<minTop)continue;
            String combined=Rules.normalized(n.text+" "+n.desc);
            if(combined.contains("发送")&&!combined.contains("已发送")&&!combined.contains("重新发送")){
                return n;
            }
        }
        Node editor=composer();
        if(editor==null||screenWidth<=0)return null;
        int tol=Math.max(24,Math.round(screenWidth*0.03f));
        int maxW=Math.round(screenWidth*0.35f);
        int maxH=Math.max(200,Math.round(screenHeight*0.18f));
        Node best=null;
        for(Node n:nodes){
            if(!n.shown()||!n.clickable||n==editor)continue;
            if(n.rect.width()>=maxW||n.rect.height()>=maxH)continue;
            if(n.rect.left<editor.rect.right-tol||n.rect.top>=editor.rect.bottom+tol||n.rect.bottom<=editor.rect.top-tol)continue;
            String combined=Rules.normalized(n.text+" "+n.desc);
            if(!combined.isEmpty())continue;
            if(best==null||n.rect.right>best.rect.right)best=n;
        }
        return best;
    }

    // Per-account, in-memory only. Never put draft text in diagnostic messages.
    static class LearningDrafts {
        final Set<String> seen=new HashSet<>();
        boolean observed;
        void remember(Ui page){
            Node editor=page.composer();
            if(editor==null)return;
            observed=true;
            if(!editor.hint)seen.add(Rules.normalized(editor.text));
        }
    }

    // One opportunity to submit per card. Automatic generation permanently disarms it.
    static class LearningTurn {
        final LearningDrafts drafts;
        final String card;
        String candidate;
        boolean closed;
        LearningTurn(LearningDrafts drafts,Node pick){
            this.drafts=drafts;
            card=Rules.normalized(pick.text+" "+pick.desc);
        }
        private boolean leftWelfare;
        boolean awaitingExit(boolean welfare,long elapsedMs){
            if(!welfare)leftWelfare=true;
            return !closed && !leftWelfare && elapsedMs<3500;
        }
        Node observe(Ui page){
            if(closed)return null;
            if(page==null || page.generating() || page.loginPage() || page.drawerOpen() || page.welfare()){
                closed=true;
                return null;
            }
            Node editor=page.composer();
            if(editor==null || editor.hint || editor.text.trim().isEmpty()){
                if(candidate!=null)closed=true;
                return null;
            }
            String key=Rules.normalized(editor.text);
            if(drafts.seen.contains(key) || (candidate!=null && !candidate.equals(editor.text))){
                closed=true;
                return null;
            }
            if(!drafts.observed && (key.length()<6 || !card.contains(key)))return null;
            if(candidate==null){
                candidate=editor.text;
                return null;
            }
            Node send=null;
            for(Node n:page.nodes){
                if(!n.shown() || !n.clickable || !("发送消息".equals(n.desc) || "发送消息".equals(n.text) || "发送".equals(n.desc) || "发送".equals(n.text)))continue;
                if(n.rect.centerX()<=editor.rect.centerX() || n.rect.top>=editor.rect.bottom || n.rect.bottom<=editor.rect.top)continue;
                if(send!=null)return null;
                send=n;
            }
            if(send!=null){
                closed=true;
                drafts.seen.add(key);
            }
            return send;
        }
    }
    boolean generating(){
        for(Node n:nodes)if(n.shown()&&(n.desc.contains("中断模型回复")||n.desc.contains("停止生成")||n.desc.contains("停止回答")))return true;
        return false;
    }
    static Boolean nativeClick(AccessibilityNodeInfo info,Node target){
        Rect r=new Rect();info.getBoundsInScreen(r);
        if(r.equals(target.rect)&&value(info.getClassName()).equals(target.cls)&&value(info.getText()).equals(target.text)&&value(info.getContentDescription()).equals(target.desc)){
            AccessibilityNodeInfo p=AccessibilityNodeInfo.obtain(info);
            try{for(int level=0;p!=null&&level<6;level++){
                if(p.isClickable())return p.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                AccessibilityNodeInfo next=p.getParent();p.recycle();p=next;
            }}finally{if(p!=null)p.recycle();}
            return false;
        }
        for(int i=0;i<info.getChildCount();i++){AccessibilityNodeInfo c=info.getChild(i);if(c!=null){Boolean result;try{result=nativeClick(c,target);}finally{c.recycle();}if(result!=null)return result;}}
        return null;
    }
}

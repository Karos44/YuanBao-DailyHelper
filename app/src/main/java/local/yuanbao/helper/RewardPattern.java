package local.yuanbao.helper;

/** Local guard for the calibrated green reward card. Does not retain screenshots. */
public final class RewardPattern {
    public interface Pixels { int at(int x,int y); }
    static boolean white(int c){return ((c>>16)&255)>220&&((c>>8)&255)>220&&(c&255)>215;}
    static boolean green(int c){int r=(c>>16)&255,g=(c>>8)&255,b=c&255;return r<110&&g>145&&g>r+65&&b<190;}
    static int p(Pixels pixels,int w,int h,int x,int y){return pixels.at(x*w/720,y*h/1600);}
    public static boolean matches(int w,int h,Pixels pixels){
        double ratio=h>0?(double)w/h:0;
        if(w<320||h<600||ratio<0.38||ratio>0.62)return false;
        return white(p(pixels,w,h,110,800))&&white(p(pixels,w,h,610,800))
            &&white(p(pixels,w,h,360,1140))
            &&green(p(pixels,w,h,250,1050))&&green(p(pixels,w,h,470,1050))
            &&white(p(pixels,w,h,360,1252))
            &&!white(p(pixels,w,h,40,800));
    }
}

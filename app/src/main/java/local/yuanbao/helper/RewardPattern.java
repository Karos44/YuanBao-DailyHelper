package local.yuanbao.helper;

/** Dynamic theme- and resolution-independent detector for the floating reward card. Does not retain screenshots. */
public final class RewardPattern {
    public interface Pixels { int at(int x,int y); }

    public static final class Hit {
        public final int claimX,claimY,closeX,closeY;
        Hit(int claimX,int claimY,int closeX,int closeY){
            this.claimX=claimX;
            this.claimY=claimY;
            this.closeX=closeX;
            this.closeY=closeY;
        }
    }

    static boolean white(int c){return ((c>>16)&255)>215&&((c>>8)&255)>215&&(c&255)>210;}
    static boolean green(int c){int r=(c>>16)&255,g=(c>>8)&255,b=c&255;return r<110&&g>145&&g>r+65&&b<190;}
    static boolean neonGreen(int c){int r=(c>>16)&255,g=(c>>8)&255,b=c&255;return r<60&&g>190&&g>r+130&&b<190;}
    static boolean darkCard(int c){
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        int hi=Math.max(r,Math.max(g,b)),lo=Math.min(r,Math.min(g,b));
        return r>=18&&r<=58&&g>=18&&g<=58&&b>=18&&b<=60&&(hi-lo)<=10;
    }
    static boolean sameColor(int a,int b,int tol){
        return Math.abs(((a>>16)&255)-((b>>16)&255))<=tol
                &&Math.abs(((a>>8)&255)-((b>>8)&255))<=tol
                &&Math.abs((a&255)-(b&255))<=tol;
    }
    static int luma(int c){return (((c>>16)&255)+((c>>8)&255)+(c&255))/3;}

    public static boolean matches(int w,int h,Pixels pixels){
        return detect(w,h,pixels)!=null;
    }

    public static Hit detect(int w,int h,Pixels pixels){
        if(w<320||h<500||pixels==null)return null;
        int cx=w/2;
        int flankL=Math.max(0,cx-w/7),flankR=Math.min(w-1,cx+w/7);
        int yStart=(int)(h*0.45),yEnd=(int)(h*0.82);
        int yStep=Math.max(2,h/400);

        int bestTop=-1,bestBot=-1,curTop=-1;
        for(int y=yStart;y<=yEnd;y+=yStep){
            if(green(pixels.at(flankL,y))&&green(pixels.at(flankR,y))){
                if(curTop<0)curTop=y;
                if(y-curTop>(bestBot-bestTop)){bestTop=curTop;bestBot=y;}
            }else{
                curTop=-1;
            }
        }
        if(bestTop<0)return null;
        int btnH=bestBot-bestTop;
        if(btnH<h*0.025||btnH>h*0.10)return null;
        int btnMidY=(bestTop+bestBot)/2;

        int xStep=Math.max(2,w/240);
        int btnLeft=flankL;
        while(btnLeft-xStep>=0&&green(pixels.at(btnLeft-xStep,btnMidY)))btnLeft-=xStep;
        int btnRight=flankR;
        while(btnRight+xStep<w&&green(pixels.at(btnRight+xStep,btnMidY)))btnRight+=xStep;
        int btnW=btnRight-btnLeft;
        if(btnW<w*0.25||btnW>w*0.78)return null;
        if(Math.abs((btnLeft+btnRight)/2-cx)>w*0.07)return null;

        int padX=Math.max(6,btnW/10);
        int inL=Math.max(0,btnLeft-padX),inR=Math.min(w-1,btnRight+padX);
        int lowY=Math.min(h-8,bestBot+Math.max(6,btnH/3));
        int cL=pixels.at(inL,btnMidY),cR=pixels.at(inR,btnMidY),cLow=pixels.at(cx,lowY);
        if(!sameColor(cL,cR,14)||!sameColor(cL,cLow,14))return null;

        boolean candLight=white(cL)&&white(cR)&&white(cLow);
        boolean candDark=!candLight&&darkCard(cL)&&darkCard(cR)&&darkCard(cLow)
                &&neonGreen(pixels.at(flankL,btnMidY))&&neonGreen(pixels.at(flankR,btnMidY));
        if(!candLight&&!candDark)return null;

        // Trace card bounds on two rows and clamp inward so background patches never inflate card width.
        int edgeTol=candLight?14:7;
        int leftMid=inL,leftTop=inL;
        while(leftMid-xStep>=0&&sameColor(pixels.at(leftMid-xStep,btnMidY),cL,edgeTol))leftMid-=xStep;
        while(leftTop-xStep>=0&&sameColor(pixels.at(leftTop-xStep,bestTop),cL,edgeTol))leftTop-=xStep;
        int cardLeft=Math.max(leftMid,leftTop);

        int rightMid=inR,rightTop=inR;
        while(rightMid+xStep<w&&sameColor(pixels.at(rightMid+xStep,btnMidY),cR,edgeTol))rightMid+=xStep;
        while(rightTop+xStep<w&&sameColor(pixels.at(rightTop+xStep,bestTop),cR,edgeTol))rightTop+=xStep;
        int cardRight=Math.min(rightMid,rightTop);

        int minMargin=Math.max(4,w/30);
        int cardW=cardRight-cardLeft;
        if(cardLeft<minMargin||cardRight>w-1-minMargin)return null;
        if(cardW<btnW+2*padX||cardW>(int)(w*0.92))return null;
        if(Math.abs((cardLeft+cardRight)/2-cx)>w*0.08)return null;

        int cardBot=lowY;
        while(cardBot+yStep<h-8&&sameColor(pixels.at(cx,cardBot+yStep),cLow,edgeTol))cardBot+=yStep;
        if(cardBot>=h-20||cardBot-bestBot>btnH*2)return null;

        // Multi-row outer backdrop verification near card edges (avoids side overlay tabs and single-row bright thumbnails).
        int outPad=Math.max(10,w/36);
        int outL=Math.max(2,cardLeft-outPad),outR=Math.min(w-3,cardRight+outPad);
        int lightHitsL=0,lightHitsR=0;
        int minOutL=255,minOutR=255,maxOutL=0,maxOutR=0;
        int cLuma=luma(cL);
        for(int dy=-3;dy<=3;dy++){
            int sy=Math.max(8,Math.min(h-8,btnMidY+dy*btnH));
            int oL=pixels.at(outL,sy),oR=pixels.at(outR,sy);
            int lL=luma(oL),lR=luma(oR);
            if(!white(oL)&&cLuma-lL>=45)lightHitsL++;
            if(!white(oR)&&cLuma-lR>=45)lightHitsR++;
            if(lL<minOutL)minOutL=lL;
            if(lR<minOutR)minOutR=lR;
            if(lL>maxOutL)maxOutL=lL;
            if(lR>maxOutR)maxOutR=lR;
        }
        if(candLight){
            if(lightHitsL<4||lightHitsR<4)return null;
        }else{
            if(maxOutL>95||maxOutR>95||minOutL>28||minOutR>28)return null;
        }

        int scanTop=cardBot+Math.max(4,btnH/8);
        int scanBot=Math.min(h-8,cardBot+btnH*3);
        int xStepY=Math.max(1,h/1200);
        int xMinY=-1,xMaxY=-1,xHits=0;
        for(int y=scanTop;y<=scanBot;y+=xStepY){
            int c=pixels.at(cx,y);
            int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
            int hi=Math.max(r,Math.max(g,b)),lo=Math.min(r,Math.min(g,b));
            if(r>165&&g>165&&b>165&&(hi-lo)<35){
                if(xMinY<0)xMinY=y;
                xMaxY=y;
                xHits++;
            }else if(xHits>0&&(y-xMinY)>Math.max(24,(int)(h*0.05)))break;
        }
        if(xHits<2||(xMaxY-xMinY)>Math.max(20,(int)(h*0.06)))return null;
        return new Hit(cx,btnMidY,cx,(xMinY+xMaxY)/2);
    }
}

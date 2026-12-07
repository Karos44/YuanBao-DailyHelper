package android.graphics;

// JVM-only geometry support for testing the real Ui selectors without an emulator.
public class Rect {
    public int left,top,right,bottom;
    public Rect(){}
    public Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
    public int width(){return right-left;}
    public int height(){return bottom-top;}
    public int centerX(){return (left+right)>>1;}
    public int centerY(){return (top+bottom)>>1;}
    public float exactCenterX(){return (left+right)*.5f;}
    public float exactCenterY(){return (top+bottom)*.5f;}
    public String toShortString(){return left+","+top+","+right+","+bottom;}
    @Override public boolean equals(Object o){if(!(o instanceof Rect))return false;Rect r=(Rect)o;return left==r.left&&top==r.top&&right==r.right&&bottom==r.bottom;}
    @Override public int hashCode(){return left*31+top*17+right*7+bottom;}
}

import local.yuanbao.helper.RewardPattern;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.File;

public class RewardPatternTest {
    public static void main(String[] args)throws Exception{
        if(args.length<2)throw new IllegalArgumentException("Positive reward PNG, followed by negative screenshots");
        for(int i=0;i<args.length;i++){
            BufferedImage image=ImageIO.read(new File(args[i]));
            boolean match=RewardPattern.matches(image.getWidth(),image.getHeight(),image::getRGB);
            if(match!=(i==0))throw new AssertionError("Unexpected match="+match+": "+args[i]);
        }
        System.out.println(args.length+" real-screen reward recognition checks passed");
    }
}

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;

/** Build-time only: preserve the channel's original logo, not a redrawn mascot. */
class GenerateHubIcons {
    public static void main(String[] args) throws Exception {
        var source = ImageIO.read(Path.of(args[0]).toFile());
        if (source == null || source.getWidth() != 1080 || source.getHeight() != 1920)
            throw new IllegalStateException("Unexpected original quiz template dimensions");
        var logo = source.getSubimage(470, 1465, 140, 184);
        int left=logo.getWidth(), top=logo.getHeight(), right=-1, bottom=-1;
        for(int y=0;y<logo.getHeight();y++) for(int x=0;x<logo.getWidth();x++) {
            int rgb=logo.getRGB(x,y);
            if(((rgb>>16)&255)>60 && ((rgb>>8)&255)>45) {
                left=Math.min(left,x); top=Math.min(top,y);
                right=Math.max(right,x); bottom=Math.max(bottom,y);
            }
        }
        if(right<=left || bottom<=top) throw new IllegalStateException("Original logo not found");
        logo=logo.getSubimage(left,top,right-left+1,bottom-top+1);
        var out=Path.of(args[1]); Files.createDirectories(out);
        // The in-app mark must have real alpha, not a black rectangle or a blend mode.
        var transparent = new BufferedImage(logo.getWidth(),logo.getHeight(),BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<logo.getHeight();y++) for(int x=0;x<logo.getWidth();x++) {
            int rgb=logo.getRGB(x,y);
            int red=(rgb>>16)&255, green=(rgb>>8)&255;
            // Original source uses exactly two colours (black and the official yellow).
            if(red>60 && green>45)transparent.setRGB(x,y,0xff000000 | (rgb&0xffffff));
        }
        var mark=new BufferedImage(transparent.getWidth()*3,transparent.getHeight()*3,BufferedImage.TYPE_INT_ARGB);
        var graphics=mark.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(transparent,0,0,mark.getWidth(),mark.getHeight(),null);
        } finally { graphics.dispose(); }
        if(!ImageIO.write(mark,"png",out.resolve("brand-logo.png").toFile()))
            throw new IllegalStateException("PNG encoder unavailable");
        // Home screen icons remain opaque for iOS and Android launchers.
        icon(transparent,out.resolve("apple-touch-icon.png"),180,.78);
        icon(transparent,out.resolve("favicon-32x32.png"),32,.82);
        icon(transparent,out.resolve("icon-192.png"),192,.78);
        icon(transparent,out.resolve("icon-512.png"),512,.78);
        icon(transparent,out.resolve("icon-maskable-512.png"),512,.62);
    }
    static void icon(BufferedImage logo,Path path,int size,double fill) throws Exception {
        var canvas=new BufferedImage(size,size,BufferedImage.TYPE_INT_RGB);
        var g=canvas.createGraphics();
        try {
            g.setColor(Color.BLACK);g.fillRect(0,0,size,size);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            double scale=size*fill/Math.max(logo.getWidth(),logo.getHeight());
            int w=(int)Math.round(logo.getWidth()*scale),h=(int)Math.round(logo.getHeight()*scale);
            g.drawImage(logo,(size-w)/2,(size-h)/2,w,h,null);
        }finally{g.dispose();}
        if(!ImageIO.write(canvas,"png",path.toFile()))throw new IllegalStateException("PNG encoder unavailable");
    }
}

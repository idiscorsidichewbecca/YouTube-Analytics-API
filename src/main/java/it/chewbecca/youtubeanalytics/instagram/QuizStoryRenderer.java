package it.chewbecca.youtubeanalytics.instagram;

import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import java.awt.*;
import java.awt.font.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.List;

/** Deterministic text overlay: the original logo and frame are never redrawn. */
public final class QuizStoryRenderer {
    private static final Color GOLD=new Color(0xFED000);
    private QuizStoryRenderer(){}
    public static byte[] defaultTemplate(){
        try(var in=QuizStoryRenderer.class.getResourceAsStream("/instagram/quiz-template.png")){
            if(in==null)throw new IllegalStateException("Template quiz non disponibile");
            return in.readAllBytes();
        }catch(IOException e){throw new IllegalStateException("Template quiz non leggibile",e);}
    }

    public static synchronized byte[] render(byte[] template,String continuity,String body,String footer,boolean solution){
        try {
            var background=ImageIO.read(new ByteArrayInputStream(template));
            if(background==null||background.getWidth()!=1080||background.getHeight()!=1920)
                throw new IllegalArgumentException("Il template deve essere 1080x1920");
            var canvas=new BufferedImage(1080,1920,BufferedImage.TYPE_INT_RGB);
            var g=canvas.createGraphics();
            try {
                g.drawImage(background,0,0,null);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
                block(g,solution?"LA SOLUZIONE":"QUIZ DI OGGI",GOLD,Font.BOLD,62,46,135,245,810,105);
                block(g,continuity+"  •  LIVELLO ESPERTO",GOLD,Font.PLAIN,30,24,135,350,810,65);
                block(g,body,Color.WHITE,Font.BOLD,solution?56:72,solution?28:34,135,420,810,solution?645:750);
                if(footer!=null&&!footer.isBlank())
                    block(g,footer,solution?Color.WHITE:GOLD,solution?Font.PLAIN:Font.BOLD,solution?31:46,solution?18:26,135,solution?1090:1220,810,solution?285:145);
            }finally{g.dispose();}
            var out=new ByteArrayOutputStream();
            var writers=ImageIO.getImageWritersByFormatName("jpeg");
            if(!writers.hasNext())throw new IllegalStateException("JPEG non disponibile");
            var writer=writers.next();
            try(var imageOut=ImageIO.createImageOutputStream(out)){
                writer.setOutput(imageOut);
                var p=writer.getDefaultWriteParam();
                p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                p.setCompressionQuality(0.94f);
                writer.write(null,new javax.imageio.IIOImage(canvas,null,null),p);
            }finally{writer.dispose();}
            return out.toByteArray();
        }catch(IOException e){throw new IllegalStateException("Impossibile renderizzare la storia",e);}
    }
    /** Minimal opinion stories, independent of the quiz background. */
    public static synchronized byte[] renderOpinion(String question,String cta){
        var canvas=new BufferedImage(1080,1920,BufferedImage.TYPE_INT_RGB);
        var g=canvas.createGraphics();
        try{
            g.setColor(Color.BLACK);
            g.fillRect(0,0,1080,1920);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            boolean footer=cta!=null&&!cta.isBlank();
            block(g,question,GOLD,Font.BOLD,88,36,100,footer?460:510,880,footer?800:900);
            if(footer)block(g,cta,Color.WHITE,Font.PLAIN,40,28,100,1290,880,110);
        }finally{g.dispose();}
        try(var out=new ByteArrayOutputStream()){
            if(!ImageIO.write(canvas,"jpeg",out))throw new IllegalStateException("JPEG non disponibile");
            return out.toByteArray();
        }catch(IOException e){throw new IllegalStateException("Impossibile renderizzare la storia",e);}
    }

    private static void block(Graphics2D g,String value,Color color,int style,int max,int min,int x,int y,int width,int height){
        String text=value==null?"":value.strip().replaceAll("\\s+"," ");
        if(text.isEmpty())return;
        for(int size=max;size>=min;size-=1){
            var attributed=new AttributedString(text);
            attributed.addAttribute(TextAttribute.FONT,new Font(Font.SANS_SERIF,style,size));
            var iterator=attributed.getIterator();
            var measurer=new LineBreakMeasurer(iterator,g.getFontRenderContext());
            List<TextLayout> lines=new ArrayList<>();
            float total=0;
            while(measurer.getPosition()<iterator.getEndIndex()){
                var line=measurer.nextLayout(width);
                if(line==null)break;
                lines.add(line);
                total+=line.getAscent()+line.getDescent()+Math.max(line.getLeading(),size*.12f);
            }
            if(measurer.getPosition()!=iterator.getEndIndex()||total>height||
                    lines.stream().anyMatch(l->l.getAdvance()>width+1))continue;
            g.setColor(color);
            float baseline=y+(height-total)/2;
            for(var line:lines){
                baseline+=line.getAscent();
                line.draw(g,x+(width-line.getAdvance())/2,baseline);
                baseline+=line.getDescent()+Math.max(line.getLeading(),size*.12f);
            }
            return;
        }
        throw new IllegalArgumentException("Testo troppo lungo per il template: accorciare senza troncare le informazioni");
    }
}

package it.chewbecca.youtubeanalytics.thumbnail;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;

public final class ThumbnailImages {
    private ThumbnailImages() {}

    public static synchronized byte[] normalize(Path image) throws IOException {
        try (var input = ImageIO.createImageInputStream(image.toFile())) {
            if (input == null) throw new IllegalArgumentException("Immagine non leggibile");
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("Carica un file JPG o PNG valido");
            var reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("jpeg") && !format.equals("png")) {
                    throw new IllegalArgumentException("Carica un file JPG o PNG valido");
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= height || width < 640 || (long) width * height > 24_000_000) {
                    throw new IllegalArgumentException("Serve un'immagine orizzontale larga almeno 640 pixel");
                }
                // Decode near the target size instead of allocating the full source raster.
                int factor=Math.max(1,Math.min(width/1280,height/720));
                var param=reader.getDefaultReadParam();
                param.setSourceSubsampling(factor,factor,0,0);
                var decoded=reader.read(0,param);
                try { return fit(decoded,1280,720); }
                finally { decoded.flush(); }
            } finally {
                reader.dispose();
            }
        }
    }

    public static synchronized byte[] boundedJpeg(byte[] normalized) throws IOException {
        if(normalized.length<=400000)return normalized;
        BufferedImage image=ImageIO.read(new ByteArrayInputStream(normalized));
        if(image==null||image.getWidth()!=1280||image.getHeight()!=720)throw new IllegalArgumentException("JPEG non normalizzato");
        for(float quality:new float[]{.82f,.72f,.62f,.52f,.42f,.32f}){
            var writer=ImageIO.getImageWritersByFormatName("jpeg").next();
            try(var out=new ByteArrayOutputStream();var stream=ImageIO.createImageOutputStream(out)){
                writer.setOutput(stream);
                var params=writer.getDefaultWriteParam();
                params.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
                params.setCompressionQuality(quality);
                writer.write(null,new javax.imageio.IIOImage(image,null,null),params);
                stream.flush();
                if(out.size()<=400000){image.flush();return out.toByteArray();}
            }finally{writer.dispose();}
        }
        image.flush();
        throw new IllegalArgumentException("Copertina oltre 400 KB dopo compressione");
    }
    public static synchronized byte[] preview(byte[] jpeg) throws IOException {
        var decoded=ImageIO.read(new ByteArrayInputStream(jpeg));
        if(decoded==null)throw new IllegalArgumentException("JPEG non valido");
        try{return fit(decoded,480,270);}finally{decoded.flush();}
    }

    private static byte[] fit(BufferedImage original, int width, int height) throws IOException {
        var target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        try {
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, width, height);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            double scale = Math.min((double) width / original.getWidth(), (double) height / original.getHeight());
            int scaledWidth = (int) Math.round(original.getWidth() * scale);
            int scaledHeight = (int) Math.round(original.getHeight() * scale);
            g.drawImage(original, (width - scaledWidth) / 2, (height - scaledHeight) / 2,
                    scaledWidth, scaledHeight, null);
        } finally {
            g.dispose();
        }
        try (var out = new ByteArrayOutputStream()) {
            ImageIO.write(target, "jpg", out);
            return out.toByteArray();
        } finally { target.flush(); }
    }
}

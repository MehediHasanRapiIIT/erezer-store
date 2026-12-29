package kn.org.deliverybackend.util;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Light copies of a shop picture for the pages that show it small. The original is always kept as uploaded. Product photos are uploaded at full size, often
 * as PNG (1.5–2.5 MB each); a page of 78 cards then asked a phone for 150 MB. A copy {@code width} pixels wide,
 * saved as JPEG, looks the same on a phone at a tenth of the size or less.
 *
 * <p>Pure image work, no storage: {@link #make} takes the original's bytes and returns the copies. A picture with
 * transparent parts stays PNG (a JPEG would fill them in); a phone photo is turned the way the phone meant it (the
 * EXIF orientation browsers apply to the original); an animated GIF or a format Java can't read (WebP, AVIF, HEIC)
 * gets no copy, and the page shows the original.
 */
public final class ImageVariants {

    /**
     * The copies kept beside every product and banner picture: name (the folder) → widest it may be. Only lists
     * use a copy (cards, flash sale, categories, search, cart, thumbnails); the product page's photo and the
     * banners show the original, exactly as uploaded (the owner's choice, 2026-12-29).
     */
    public static final Map<String, Integer> SIZES = Map.of("sm", 640);

    /** Pictures larger than this many pixels are read at a fraction of their size, never whole. */
    private static final long MAX_DECODED_PIXELS = 12_000_000L;
    private static final float JPEG_QUALITY = 0.82f;

    /** One light copy: its bytes and the type to serve it as. */
    public record Variant(byte[] bytes, String contentType) {
    }

    private ImageVariants() {
    }

    /**
     * The light copies of {@code original}, by size name; empty when the picture can't be read (the page then shows
     * the original). A copy that would come out no smaller than the original is the original itself.
     */
    public static Map<String, Variant> make(byte[] original, String originalContentType) {
        Map<String, Variant> out = new LinkedHashMap<>();
        BufferedImage image = read(original).orElse(null);
        if (image == null) return out;
        image = orient(image, exifOrientation(original));
        boolean transparent = hasTransparency(image);
        for (Map.Entry<String, Integer> size : SIZES.entrySet()) {
            BufferedImage scaled = scaleToWidth(image, size.getValue());
            try {
                byte[] bytes = transparent ? png(scaled) : jpeg(scaled);
                String type = transparent ? "image/png" : "image/jpeg";
                if (bytes.length >= original.length && originalContentType != null) {
                    out.put(size.getKey(), new Variant(original, originalContentType));
                } else {
                    out.put(size.getKey(), new Variant(bytes, type));
                }
            } catch (IOException e) {
                return new LinkedHashMap<>();
            }
        }
        return out;
    }

    /**
     * Where a size's copy lives: the same bucket, in the size's folder, under the original's own name
     * ({@code product-images/abc.png} → {@code product-images/sm/abc.png}).
     */
    public static String objectName(String size, String originalName) {
        return size + "/" + originalName;
    }

    // ── reading ──────────────────────────────────────────────────────────────

    private static Optional<BufferedImage> read(byte[] bytes) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (in == null) return Optional.empty();
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return Optional.empty();
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, false, true);
                // An animated GIF loses its movement in a still copy: leave it as it is.
                if ("gif".equalsIgnoreCase(reader.getFormatName()) && reader.getNumImages(true) > 1) {
                    return Optional.empty();
                }
                int w = reader.getWidth(0);
                int h = reader.getHeight(0);
                ImageReadParam param = reader.getDefaultReadParam();
                // A huge photo is read at a fraction of its size: no copy is wider than 640, and reading
                // every pixel of a 50-megapixel picture would take hundreds of MB.
                int step = 1;
                while ((long) (w / step) * (h / step) > MAX_DECODED_PIXELS) step++;
                if (step > 1) param.setSourceSubsampling(step, step, 0, 0);
                return Optional.ofNullable(reader.read(0, param));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();   // a CMYK JPEG, a broken file: the original is shown
        }
    }

    // ── orientation ──────────────────────────────────────────────────────────

    /** The EXIF orientation of a JPEG (1 = as stored), read from its APP1 segment. */
    static int exifOrientation(byte[] b) {
        if (b.length < 4 || (b[0] & 0xFF) != 0xFF || (b[1] & 0xFF) != 0xD8) return 1;
        int i = 2;
        while (i + 4 <= b.length && (b[i] & 0xFF) == 0xFF) {
            int marker = b[i + 1] & 0xFF;
            int len = ((b[i + 2] & 0xFF) << 8) | (b[i + 3] & 0xFF);
            if (marker == 0xDA || len < 2) break;   // image data starts: no EXIF before it
            int seg = i + 4;
            if (marker == 0xE1 && seg + 14 <= b.length && b[seg] == 'E' && b[seg + 1] == 'x' && b[seg + 2] == 'i'
                    && b[seg + 3] == 'f') {
                int tiff = seg + 6;
                boolean little = b[tiff] == 'I';
                int ifd = tiff + int32(b, tiff + 4, little);
                if (ifd + 2 > b.length) return 1;
                int entries = int16(b, ifd, little);
                for (int e = 0; e < entries; e++) {
                    int entry = ifd + 2 + e * 12;
                    if (entry + 12 > b.length) return 1;
                    if (int16(b, entry, little) == 0x0112) {
                        int v = int16(b, entry + 8, little);
                        return v >= 1 && v <= 8 ? v : 1;
                    }
                }
                return 1;
            }
            i += 2 + len;
        }
        return 1;
    }

    private static int int16(byte[] b, int at, boolean little) {
        return little ? (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8) : ((b[at] & 0xFF) << 8) | (b[at + 1] & 0xFF);
    }

    private static int int32(byte[] b, int at, boolean little) {
        return little
                ? (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8) | ((b[at + 2] & 0xFF) << 16) | ((b[at + 3] & 0xFF) << 24)
                : ((b[at] & 0xFF) << 24) | ((b[at + 1] & 0xFF) << 16) | ((b[at + 2] & 0xFF) << 8) | (b[at + 3] & 0xFF);
    }

    /** Turns the picture the way EXIF says it should be seen, as a browser does for the original. */
    static BufferedImage orient(BufferedImage src, int orientation) {
        if (orientation <= 1 || orientation > 8) return src;
        int w = src.getWidth();
        int h = src.getHeight();
        boolean swap = orientation >= 5;
        int ow = swap ? h : w;
        int oh = swap ? w : h;
        int[] in = src.getRGB(0, 0, w, h, null, 0, w);
        int[] out = new int[in.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int dx;
                int dy;
                switch (orientation) {
                    case 2 -> { dx = w - 1 - x; dy = y; }            // mirrored
                    case 3 -> { dx = w - 1 - x; dy = h - 1 - y; }    // upside down
                    case 4 -> { dx = x; dy = h - 1 - y; }            // mirrored upside down
                    case 5 -> { dx = y; dy = x; }                    // mirrored, on its side
                    case 6 -> { dx = h - 1 - y; dy = x; }            // turned a quarter right
                    case 7 -> { dx = h - 1 - y; dy = w - 1 - x; }    // mirrored, on its other side
                    default -> { dx = y; dy = w - 1 - x; }           // 8: turned a quarter left
                }
                out[dy * ow + dx] = in[y * w + x];
            }
        }
        BufferedImage result = new BufferedImage(ow, oh, src.getColorModel().hasAlpha()
                ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        result.setRGB(0, 0, ow, oh, out, 0, ow);
        return result;
    }

    // ── scaling and writing ──────────────────────────────────────────────────

    private static boolean hasTransparency(BufferedImage img) {
        if (!img.getColorModel().hasAlpha()) return false;
        // Look at a grid of points rather than every pixel: enough to find a cut-out background.
        int stepX = Math.max(1, img.getWidth() / 200);
        int stepY = Math.max(1, img.getHeight() / 200);
        for (int y = 0; y < img.getHeight(); y += stepY) {
            for (int x = 0; x < img.getWidth(); x += stepX) {
                if ((img.getRGB(x, y) >>> 24) < 250) return true;
            }
        }
        return false;
    }

    /** Never wider than {@code maxWidth}, never enlarged; halved step by step so the result stays sharp. */
    static BufferedImage scaleToWidth(BufferedImage src, int maxWidth) {
        int type = src.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage current = src;
        int targetW = Math.min(maxWidth, src.getWidth());
        int targetH = Math.max(1, Math.round(src.getHeight() * (targetW / (float) src.getWidth())));
        if (targetW == src.getWidth() && src.getType() == type) return src;
        int w = src.getWidth();
        int h = src.getHeight();
        do {
            w = Math.max(targetW, w / 2);
            h = Math.max(targetH, h / 2);
            BufferedImage next = new BufferedImage(w, h, type);
            Graphics2D g = next.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(current, 0, 0, w, h, null);
            g.dispose();
            current = next;
        } while (w != targetW || h != targetH);
        return current;
    }

    private static byte[] jpeg(BufferedImage img) throws IOException {
        BufferedImage rgb = img;
        if (img.getType() != BufferedImage.TYPE_INT_RGB) {
            rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, img.getWidth(), img.getHeight());
            g.drawImage(img, 0, 0, null);
            g.dispose();
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);   // shows blurry-to-sharp on slow phones
            writer.write(null, new IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    private static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(img, "png", bytes);
        return bytes.toByteArray();
    }
}

package kn.org.deliverybackend.util;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** The light copies lists show: small, upright, transparent where the original is. */
class ImageVariantsTest {

    /** A photo-like picture (gradient and noise), as a heavy PNG the way product photos are uploaded. */
    private static byte[] photoPng(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setPaint(new GradientPaint(0, 0, new Color(200, 60, 40), w, h, new Color(20, 40, 160)));
        g.fillRect(0, 0, w, h);
        g.dispose();
        Random r = new Random(1);
        for (int i = 0; i < w * h / 4; i++) {
            int x = r.nextInt(w), y = r.nextInt(h);
            img.setRGB(x, y, img.getRGB(x, y) ^ (r.nextInt(0x20) * 0x010101));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static BufferedImage decode(byte[] bytes) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(bytes));
    }

    @Test
    void aHeavyProductPhotoGetsASmallJpegForLists() throws Exception {
        byte[] original = photoPng(1080, 1350);
        Map<String, ImageVariants.Variant> copies = ImageVariants.make(original, "image/png");
        ImageVariants.Variant sm = copies.get("sm");
        assertNotNull(sm);
        assertEquals("image/jpeg", sm.contentType());
        BufferedImage img = decode(sm.bytes());
        assertEquals(640, img.getWidth());
        assertEquals(800, img.getHeight(), "the same shape as the original");
        assertTrue(sm.bytes().length * 5 < original.length,
                "at least five times lighter: " + sm.bytes().length + " vs " + original.length);
    }

    @Test
    void aPictureWithATransparentBackgroundStaysPng() throws Exception {
        BufferedImage img = new BufferedImage(1000, 1000, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillOval(200, 200, 600, 600);   // a cut-out shape on nothing
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        ImageVariants.Variant sm = ImageVariants.make(out.toByteArray(), "image/png").get("sm");
        assertEquals("image/png", sm.contentType());
        assertEquals(0, decode(sm.bytes()).getRGB(5, 5) >>> 24, "the corner is still see-through");
    }

    @Test
    void aSmallPictureIsNeverEnlarged() throws Exception {
        byte[] original = photoPng(300, 400);
        BufferedImage img = decode(ImageVariants.make(original, "image/png").get("sm").bytes());
        assertEquals(300, img.getWidth());
    }

    @Test
    void aFileThatIsNotAPictureGetsNoCopy() {
        byte[] junk = new byte[5000];
        new Random(2).nextBytes(junk);
        assertTrue(ImageVariants.make(junk, "image/jpeg").isEmpty());
    }

    @Test
    void aPhoneShotTakenSidewaysIsTurnedUpright() {
        // 4 wide × 2 high, top-left pixel red. Orientation 6: the phone was turned a quarter right.
        BufferedImage img = new BufferedImage(4, 2, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, 0xFF0000);
        BufferedImage upright = ImageVariants.orient(img, 6);
        assertEquals(2, upright.getWidth());
        assertEquals(4, upright.getHeight());
        assertEquals(0xFF0000, upright.getRGB(1, 0) & 0xFFFFFF, "the red corner ends up top-right");
    }

    @Test
    void theExifOrientationIsReadFromAJpeg() {
        // SOI, APP1 "Exif\0\0", big-endian TIFF header, one IFD entry: orientation (0x0112) = 6.
        byte[] jpeg = {
                (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0x00, 0x22,
                'E', 'x', 'i', 'f', 0, 0,
                'M', 'M', 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08,
                0x00, 0x01,
                0x01, 0x12, 0x00, 0x03, 0x00, 0x00, 0x00, 0x01, 0x00, 0x06, 0x00, 0x00,
                0x00, 0x00, 0x00, 0x00,
                (byte) 0xFF, (byte) 0xDA};
        assertEquals(6, ImageVariants.exifOrientation(jpeg));
        assertEquals(1, ImageVariants.exifOrientation(new byte[] {(byte) 0x89, 'P', 'N', 'G'}));
    }

    @Test
    void theCopyLivesInItsSizeFolderUnderTheSameName() {
        assertEquals("sm/abc.png", ImageVariants.objectName("sm", "abc.png"));
    }
}

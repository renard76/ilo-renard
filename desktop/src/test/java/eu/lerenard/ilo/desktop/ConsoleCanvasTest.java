package eu.lerenard.ilo.desktop;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.function.Consumer;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import org.junit.Test;

public class ConsoleCanvasTest {
    @Test
    public void coalescesSparseClippedBlocksWithoutLosingExistingPixels() throws Exception {
        withCanvas(canvas -> {
            canvas.setSize(12, 8);
            canvas.setVideoSize(12, 8);
            canvas.submitBlock(4, 3, 1, 1, new int[] {Color.GREEN.getRGB()});
            canvas.presentVideo();

            int[] reused = {Color.RED.getRGB(), Color.BLUE.getRGB()};
            canvas.submitBlock(-1, 0, 2, 1, reused);
            Arrays.fill(reused, Color.YELLOW.getRGB());
            canvas.submitBlock(11, 7, 2, 1, reused);
            canvas.presentVideo();

            BufferedImage rendered = paint(canvas);
            assertEquals(Color.BLUE.getRGB(), rendered.getRGB(0, 0));
            assertEquals(Color.GREEN.getRGB(), rendered.getRGB(4, 3));
            assertEquals(Color.YELLOW.getRGB(), rendered.getRGB(11, 7));
            assertEquals(Color.BLACK.getRGB(), rendered.getRGB(0, 7));

            // Même nombre de pixels, nouvelles dimensions : aucune donnée de l'ancien mode ne doit réapparaître.
            canvas.setVideoSize(8, 12);
            canvas.setSize(8, 12);
            canvas.presentVideo();
            assertEquals(new Dimension(8, 12), canvas.remoteSize());
            assertEquals(Color.BLACK.getRGB(), paint(canvas).getRGB(4, 3));
            canvas.setVideoSize(0, 0);
            canvas.presentVideo();
            assertNull(canvas.remoteSize());
        });
    }

    @Test
    public void zoomKeepsRemoteResolutionAndMapsScrolledCoordinates() throws Exception {
        withCanvas(canvas -> {
            JScrollPane scroll = new JScrollPane(canvas);
            scroll.setBorder(null);
            scroll.setSize(400, 360);
            canvas.setVideoSize(800, 600);
            canvas.submitBlock(0, 0, 8, 8, filledBlock(64, Color.RED));
            canvas.presentVideo();
            layout(scroll);

            assertFalse(scroll.getHorizontalScrollBar().isVisible());
            assertFalse(scroll.getVerticalScrollBar().isVisible());
            assertEquals(new Dimension(400, 360), canvas.getSize());
            assertEquals(new Point(200, 100), canvas.toRemote(100, 80));
            BufferedImage fitted = paint(canvas);
            assertEquals(Color.BLACK.getRGB(), fitted.getRGB(2, 29));
            assertEquals(Color.RED.getRGB(), fitted.getRGB(2, 30));

            canvas.setZoom(ConsoleCanvas.Zoom.NATIVE);
            layout(scroll);
            assertEquals(new Dimension(800, 600), canvas.getSize());
            assertEquals(new Point(100, 80), canvas.toRemote(100, 80));
            assertTrue(scroll.getHorizontalScrollBar().isVisible());
            assertTrue(scroll.getVerticalScrollBar().isVisible());

            canvas.setZoom(ConsoleCanvas.Zoom.DOUBLE);
            layout(scroll);
            assertEquals(new Dimension(1600, 1200), canvas.getSize());
            JViewport viewport = scroll.getViewport();
            viewport.setViewPosition(new Point(240, 160));
            Point local = SwingUtilities.convertPoint(viewport, 100, 80, canvas);
            assertEquals(new Point(170, 120), canvas.toRemote(local.x, local.y));
            assertEquals(new Dimension(800, 600), canvas.remoteSize());

            canvas.setZoom(ConsoleCanvas.Zoom.FIT);
            layout(scroll);
            assertEquals(new Point(0, 0), viewport.getViewPosition());
            assertFalse(scroll.getHorizontalScrollBar().isVisible());
            assertFalse(scroll.getVerticalScrollBar().isVisible());
        });
    }

    private static void withCanvas(Consumer<ConsoleCanvas> test) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ConsoleCanvas canvas = new ConsoleCanvas();
            try {
                test.accept(canvas);
            } finally {
                canvas.stop();
            }
        });
    }

    private static void layout(JScrollPane scroll) {
        scroll.doLayout();
        scroll.getViewport().doLayout();
    }

    private static int[] filledBlock(int size, Color color) {
        int[] pixels = new int[size];
        Arrays.fill(pixels, color.getRGB());
        return pixels;
    }

    private static BufferedImage paint(ConsoleCanvas canvas) {
        BufferedImage dst = new BufferedImage(canvas.getWidth(), canvas.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        try {
            canvas.paint(g);
        } finally {
            g.dispose();
        }
        return dst;
    }
}

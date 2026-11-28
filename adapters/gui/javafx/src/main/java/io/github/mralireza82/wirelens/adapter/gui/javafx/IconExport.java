package io.github.mralireza82.wirelens.adapter.gui.javafx;

import io.github.mralireza82.wirelens.adapter.gui.javafx.view.AppIcon;
import javafx.application.Platform;
import javafx.scene.image.Image;
import javafx.scene.image.PixelReader;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Build tool: renders {@link AppIcon} into the files packaging needs, from the same drawing the window uses, so the
 * .exe, the taskbar and the title bar always show the same mark. Writes {@code wirelens.ico} (16-256 px, for
 * Windows) and {@code wirelens-<size>.png} (for Linux and docs) into the folder given as the first argument.
 */
public final class IconExport {
    static final int[] SIZES = {16, 20, 24, 32, 40, 48, 64, 128, 256};

    private IconExport() {
    }

    public static void main(String[] args) throws Exception {
        Path folder = Path.of(args.length > 0 ? args[0] : "build/icons");
        Files.createDirectories(folder);
        CompletableFuture<List<byte[]>> pngs = new CompletableFuture<>();
        Platform.startup(() -> {
            try {
                List<byte[]> result = new ArrayList<>();
                for (int size : SIZES) {
                    result.add(png(AppIcon.draw(size)));
                }
                pngs.complete(result);
            } catch (RuntimeException e) {
                pngs.completeExceptionally(e);
            }
        });
        List<byte[]> images = pngs.get();
        Platform.exit();
        List<byte[]> entries = new ArrayList<>();
        for (int i = 0; i < SIZES.length; i++) {
            Files.write(folder.resolve("wirelens-" + SIZES[i] + ".png"), images.get(i));
            // Windows only decodes PNG reliably for the 256 px entry; title bars and Explorer read the small ones
            // as classic bitmaps, and show a generic icon if they are PNG.
            entries.add(SIZES[i] >= 256 ? images.get(i) : dib(ImageIO.read(new java.io.ByteArrayInputStream(images.get(i)))));
        }
        Files.write(folder.resolve("wirelens.ico"), ico(SIZES, entries));
    }

    /** A 32-bit BGRA device-independent bitmap as stored in ICO files: header, bottom-up pixels, AND mask. */
    static byte[] dib(BufferedImage image) {
        int size = image.getWidth();
        int maskRow = ((size + 31) / 32) * 4;
        ByteBuffer out = ByteBuffer.allocate(40 + size * size * 4 + maskRow * size).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(40).putInt(size).putInt(size * 2).putShort((short) 1).putShort((short) 32)
                .putInt(0).putInt(size * size * 4 + maskRow * size).putInt(0).putInt(0).putInt(0).putInt(0);
        for (int y = size - 1; y >= 0; y--) {
            for (int x = 0; x < size; x++) {
                int argb = image.getRGB(x, y);
                out.put((byte) argb).put((byte) (argb >> 8)).put((byte) (argb >> 16)).put((byte) (argb >>> 24));
            }
        }
        // AND mask all zero: transparency comes from the alpha channel
        return out.array();
    }

    /** An ICO file; each entry is either a PNG or a DIB from {@link #dib}. */
    static byte[] ico(int[] sizes, List<byte[]> pngs) {
        int headerSize = 6 + 16 * sizes.length;
        int total = headerSize + pngs.stream().mapToInt(png -> png.length).sum();
        ByteBuffer out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) 0).putShort((short) 1).putShort((short) sizes.length);
        int offset = headerSize;
        for (int i = 0; i < sizes.length; i++) {
            int size = sizes[i];
            out.put((byte) (size >= 256 ? 0 : size)).put((byte) (size >= 256 ? 0 : size));
            out.put((byte) 0).put((byte) 0);
            out.putShort((short) 1).putShort((short) 32);
            out.putInt(pngs.get(i).length).putInt(offset);
            offset += pngs.get(i).length;
        }
        pngs.forEach(out::put);
        return out.array();
    }

    private static byte[] png(Image image) {
        int width = (int) image.getWidth();
        int height = (int) image.getHeight();
        BufferedImage buffered = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        PixelReader pixels = image.getPixelReader();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                buffered.setRGB(x, y, pixels.getArgb(x, y));
            }
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            ImageIO.write(buffered, "png", bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}

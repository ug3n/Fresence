import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Comparator;
import org.jetbrains.skia.Bitmap;
import org.jetbrains.skia.Codec;
import org.jetbrains.skia.Data;

public class Decode {
    public static void main(String[] args) throws Exception {
        var files = Arrays.stream(new File(args[0]).listFiles((dir, name) -> name.endsWith(".1")))
            .sorted(Comparator.comparingLong(File::length).reversed()).toList();
        org.jetbrains.skia.impl.Library.Companion.staticLoad();
        for (var file : files) {
            long start = System.nanoTime();
            byte[] bytes = Files.readAllBytes(file.toPath());
            long read = System.nanoTime();
            Codec codec;
            try {
                codec = Codec.Companion.makeFromData(Data.Companion.makeFromBytes(bytes, 0, bytes.length));
            } catch (IllegalArgumentException e) {
                continue;
            }
            long parsed = System.nanoTime();
            var pixels = new Bitmap();
            pixels.allocPixels(codec.getImageInfo());
            codec.readPixels(pixels, 0);
            long decoded = System.nanoTime();
            System.out.printf("%9d B %5dx%-5d frames=%-4d read=%.1fms codec=%.1fms frame0=%.1fms %s%n", bytes.length,
                codec.getWidth(), codec.getHeight(), codec.getFrameCount(), (read - start) / 1e6, (parsed - read) / 1e6,
                (decoded - parsed) / 1e6, file.getName());
        }
    }
}

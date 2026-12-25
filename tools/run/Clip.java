import java.awt.Image;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class Clip {
    public static void main(String[] args) throws Exception {
        var clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
        if (args.length > 0) {
            if (!clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)) System.exit(1);
            var image = (Image) clipboard.getData(DataFlavor.imageFlavor);
            var png = new BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB);
            png.getGraphics().drawImage(image, 0, 0, null);
            ImageIO.write(png, "png", new File(args[0]));
            System.out.println(args[0] + " " + png.getWidth() + "x" + png.getHeight());
            System.exit(0);
        }
        if (!clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) System.exit(1);
        System.out.println(clipboard.getData(DataFlavor.stringFlavor));
        System.exit(0);
    }
}

import androidx.compose.material3.MaterialShapes;
import androidx.graphics.shapes.Cubic;
import androidx.graphics.shapes.Morph;
import androidx.graphics.shapes.RoundedPolygon;
import java.lang.reflect.Method;
import java.util.List;

public class M3Shapes {
    static RoundedPolygon shape(String name) throws Exception {
        Object shapes = MaterialShapes.Companion;
        return ((RoundedPolygon) shapes.getClass().getMethod("get" + name).invoke(shapes)).normalized();
    }

    static String path(List<Cubic> cubics) {
        StringBuilder d = new StringBuilder(String.format("M%.5f %.5f", cubics.get(0).getAnchor0X(), cubics.get(0).getAnchor0Y()));
        for (Cubic c : cubics) {
            d.append(String.format(" C%.5f %.5f %.5f %.5f %.5f %.5f", c.getControl0X(), c.getControl0Y(),
                c.getControl1X(), c.getControl1Y(), c.getAnchor1X(), c.getAnchor1Y()));
        }
        return d.append(" Z").toString();
    }

    public static void main(String[] args) throws Exception {
        int steps = 60;
        for (String arg : args) {
            if (arg.startsWith("--steps=")) {
                steps = Integer.parseInt(arg.substring("--steps=".length()));
            } else if (arg.equals("--list")) {
                for (Method m : MaterialShapes.Companion.getClass().getMethods()) {
                    if (m.getReturnType() == RoundedPolygon.class && m.getName().startsWith("get")) System.out.println(m.getName().substring(3));
                }
            } else if (arg.contains(":")) {
                String[] pair = arg.split(":");
                Morph morph = new Morph(shape(pair[0]), shape(pair[1]));
                for (int k = 0; k <= steps; k++) System.out.println(arg + "\t" + k + "\t" + path(morph.asCubics((float) k / steps)));
            } else {
                System.out.println(arg + "\t0\t" + path(shape(arg).getCubics()));
            }
        }
    }
}

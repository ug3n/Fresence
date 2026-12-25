import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.Arrays;

// Plays a touch plan through app_process from the shell user: one process keeps the timing that separate
// `input motionevent` calls lose. Plan lines: "<at ms> <down|move|up> <x> <y>", at ms from the start, and while a
// second finger is down "<at ms> <down2|move|up2> <x0> <y0> <x1> <y1>" with both fingers. A plan "-" is read from stdin
// as it is written (an adb shell stdin is a socket, /dev/stdin does not open). Each event
// carries its plan time and goes in without waiting for the app.
// With a package as the second argument the plan stops with exit code 3 (and a cancel for a finger that is down) once
// the focused app is another package: late touches of a long plan would otherwise land in Chrome or the launcher.
public class Inject {
    private static final int INJECT_INPUT_EVENT_MODE_ASYNC = 0;
    private static final int EXIT_APP_LEFT = 3;
    private static final long FOCUS_POLL_MS = 250;
    private static final long FOCUS_POLL_AFTER_MS = 1500;
    private static volatile String leftFor;

    // The focused app's component from `dumpsys window`, or null when none is focused or the dump is unreadable.
    private static String focusedApp() {
        try {
            Process dump = new ProcessBuilder("sh", "-c", "dumpsys window | grep -m1 mFocusedApp=").redirectErrorStream(true).start();
            String line;
            try (BufferedReader out = new BufferedReader(new InputStreamReader(dump.getInputStream()))) {
                line = out.readLine();
            }
            dump.waitFor();
            return line;
        } catch (Exception e) {
            return null;
        }
    }

    private static String otherApp(String focused, String pkg) {
        return focused != null && focused.contains("ActivityRecord") && !focused.contains(pkg + "/") ? focused.trim() : null;
    }

    public static void main(String[] args) throws Exception {
        final String pkg = args.length > 1 ? args[1] : null;
        if (pkg != null) {
            String other = otherApp(focusedApp(), pkg);
            if (other != null) {
                System.err.println("inject_stopped app_left at_ms=0 focus=\"" + other + "\"");
                System.exit(EXIT_APP_LEFT);
            }
            Thread watcher = new Thread(() -> {
                try {
                    Thread.sleep(FOCUS_POLL_AFTER_MS);
                    while (leftFor == null) {
                        leftFor = otherApp(focusedApp(), pkg);
                        Thread.sleep(FOCUS_POLL_MS);
                    }
                } catch (InterruptedException e) {
                    return;
                }
            });
            watcher.setDaemon(true);
            watcher.start();
        }
        Object manager;
        try {
            manager = Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null);
        } catch (ClassNotFoundException e) {
            manager = Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null);
        }
        Method inject = manager.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
        long start = SystemClock.uptimeMillis();
        long down = start;
        MotionEvent.PointerCoords pressed = null;
        // The short MotionEvent.obtain leaves the tool type unknown, and Compose reads that as no touch (a hold that checks PointerType.Touch ignores it).
        MotionEvent.PointerProperties[] fingers = new MotionEvent.PointerProperties[2];
        for (int i = 0; i < fingers.length; i++) {
            fingers[i] = new MotionEvent.PointerProperties();
            fingers[i].id = i;
            fingers[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
        }
        int second = 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        try (BufferedReader plan = new BufferedReader(args[0].equals("-") ? new InputStreamReader(System.in) : new FileReader(args[0]))) {
            for (String line; (line = plan.readLine()) != null; ) {
                String[] f = line.trim().split("\\s+");
                if (f.length != 4 && f.length != 6) continue;
                long at = start + Long.parseLong(f[0]);
                long wait;
                while ((wait = at - SystemClock.uptimeMillis()) > 0) Thread.sleep(wait);
                if (leftFor != null) {
                    if (pressed != null) {
                        MotionEvent cancel = MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, 1,
                                Arrays.copyOf(fingers, 1), new MotionEvent.PointerCoords[] {pressed}, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
                        inject.invoke(manager, cancel, INJECT_INPUT_EVENT_MODE_ASYNC);
                        cancel.recycle();
                    }
                    System.err.println("inject_stopped app_left at_ms=" + (at - start) + " focus=\"" + leftFor + "\"");
                    System.exit(EXIT_APP_LEFT);
                }
                int count = (f.length - 2) / 2;
                int action;
                switch (f[1]) {
                    case "down": action = MotionEvent.ACTION_DOWN; break;
                    case "up": action = MotionEvent.ACTION_UP; break;
                    case "down2": action = MotionEvent.ACTION_POINTER_DOWN | second; break;
                    case "up2": action = MotionEvent.ACTION_POINTER_UP | second; break;
                    default: action = MotionEvent.ACTION_MOVE;
                }
                if (action == MotionEvent.ACTION_DOWN) down = at;
                MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
                for (int i = 0; i < count; i++) {
                    coords[i] = new MotionEvent.PointerCoords();
                    coords[i].x = Float.parseFloat(f[2 + 2 * i]);
                    coords[i].y = Float.parseFloat(f[3 + 2 * i]);
                    coords[i].pressure = 1f;
                    coords[i].size = 1f;
                }
                MotionEvent event = MotionEvent.obtain(down, at, action, count, Arrays.copyOf(fingers, count), coords,
                        0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
                inject.invoke(manager, event, INJECT_INPUT_EVENT_MODE_ASYNC);
                event.recycle();
                pressed = action == MotionEvent.ACTION_UP ? null : coords[0];
            }
        }
    }
}

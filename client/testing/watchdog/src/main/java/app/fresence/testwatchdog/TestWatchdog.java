package app.fresence.testwatchdog;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Map;
import java.util.Set;

// A hung case may spin a looper or a frame loop that neither a JUnit timeout nor an interrupt stops. Halting the fork fails the task
// at once; a Gradle task timeout only stops the run, after which test-retry starts the case again in a new fork with no timeout left.
public final class TestWatchdog {
    private static final String TIMEOUT_PROPERTY = "fresence.test.timeout.seconds";
    private static final long DEFAULT_TIMEOUT_SECONDS = 300;
    private static final long SAMPLE_MILLIS = 2_000;
    private static final Set<String> TEST_INVOKERS = Set.of(
        "org.junit.runners.model.FrameworkMethod$1",
        "org.junit.platform.commons.util.ReflectionUtils"
    );
    private static final List<String> REFLECTION = List.of("jdk.internal.reflect.", "java.lang.reflect.", "java.lang.invoke.");

    private TestWatchdog() {
    }

    public static void premain(String args) {
        Thread thread = new Thread(TestWatchdog::watch, "test_watchdog");
        thread.setDaemon(true);
        thread.start();
    }

    private static void watch() {
        long limitMillis = Long.getLong(TIMEOUT_PROPERTY, DEFAULT_TIMEOUT_SECONDS) * 1000;
        String running = null;
        long since = System.currentTimeMillis();
        while (true) {
            try {
                Thread.sleep(SAMPLE_MILLIS);
            } catch (InterruptedException e) {
                return;
            }
            String now = runningTest();
            if (now == null || !now.equals(running)) {
                running = now;
                since = System.currentTimeMillis();
            } else if (System.currentTimeMillis() - since > limitMillis) {
                halt(now.substring(now.indexOf(' ') + 1), limitMillis);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static String runningTest() {
        for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
            StackTraceElement[] stack = entry.getValue();
            int invoker = -1;
            for (int i = 0; i < stack.length; i++) {
                if (TEST_INVOKERS.contains(stack[i].getClassName())) {
                    invoker = i;
                    break;
                }
            }
            for (int i = invoker - 1; i >= 0; i--) {
                String className = stack[i].getClassName();
                if (REFLECTION.stream().noneMatch(className::startsWith)) {
                    return entry.getKey().getId() + " " + className + "." + stack[i].getMethodName();
                }
            }
        }
        return null;
    }

    private static void halt(String test, long limitMillis) {
        PrintStream err = new PrintStream(new FileOutputStream(FileDescriptor.err), true);
        err.println("test_timeout test=\"" + test + "\" limit_seconds=" + limitMillis / 1000);
        Thread.getAllStackTraces().forEach((thread, stack) -> {
            err.println("thread name=\"" + thread.getName() + "\" state=" + thread.getState());
            for (StackTraceElement frame : stack) err.println("\tat " + frame);
        });
        err.flush();
        Runtime.getRuntime().halt(1);
    }
}

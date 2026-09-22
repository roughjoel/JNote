package com.jnote.markdown;

import javafx.application.Platform;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Starts the JavaFX platform once for every WebView test class in the JVM.
 * Platform.exit is deliberately never called between classes because the
 * toolkit cannot be restarted within the same JVM; the forked test JVM
 * terminates the platform on exit.
 */
final class FxTestBootstrap {
    private static volatile boolean started;

    private FxTestBootstrap() {
    }

    static synchronized void ensureStarted() throws InterruptedException {
        if (started) {
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        Platform.startup(() -> {
            Platform.setImplicitExit(false);
            latch.countDown();
        });
        if (!latch.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("JavaFX did not start");
        }
        started = true;
    }
}

import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import java.lang.reflect.Constructor;

/**
 * A hidden second screen, for an experiment on a virtual phone. It does exactly two things: it makes the screen, and it
 * takes it away again when "stop" arrives, when the input ends or after ten minutes. It has no command that changes or deletes anything.
 */
public class Ghost {
    static class Shell extends ContextWrapper {
        Shell(Context base) { super(base); }
        @Override public String getPackageName() { return "com.android.shell"; }
        @Override public String getOpPackageName() { return "com.android.shell"; }
        @Override public Context getApplicationContext() { return this; }
        @Override public android.content.AttributionSource getAttributionSource() { return new android.content.AttributionSource.Builder(2000).setPackageName("com.android.shell").build(); }
    }

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Class<?> thread = Class.forName("android.app.ActivityThread");
        Object system = thread.getMethod("systemMain").invoke(null);
        Context context = new Shell((Context) thread.getMethod("getSystemContext").invoke(system));
        Constructor<DisplayManager> make = DisplayManager.class.getDeclaredConstructor(Context.class);
        make.setAccessible(true);
        HandlerThread worker = new HandlerThread("ghost"); worker.start();
        ImageReader pixels = ImageReader.newInstance(1080, 2400, PixelFormat.RGBA_8888, 2);
        // The pictures are thrown away at once. Without that, the apps on this screen would stop drawing.
        pixels.setOnImageAvailableListener(r -> { try (Image i = r.acquireLatestImage()) { } catch (Exception e) { } }, new Handler(worker.getLooper()));
        int flags = 1 | 2 | 8 | 1 << 6 | 1 << 8 | 1 << 10 | 1 << 11 | 1 << 12 | 1 << 13 | 1 << 14;
        VirtualDisplay screen = make.newInstance(context).createVirtualDisplay("pixie-hidden", 1080, 2400, 420, pixels.getSurface(), flags);
        System.out.println("hidden screen " + screen.getDisplay().getDisplayId());
        long end = System.currentTimeMillis() + 10 * 60_000L;
        StringBuilder said = new StringBuilder();
        while (System.currentTimeMillis() < end) {
            if (System.in.available() > 0) { int c = System.in.read(); if (c < 0) break; said.append((char) c); if (said.toString().contains("stop")) break; } else Thread.sleep(100);
        }
        screen.release();
        System.out.println("hidden screen gone");
        System.exit(0);
    }
}

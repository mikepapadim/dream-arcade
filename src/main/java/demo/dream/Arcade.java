package demo.dream;

import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Consumer;

import ai.beestream.jitnn.Backend;
import ai.beestream.jitnn.JitnnRuntime;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.jboss.logging.Logger;

/** Dreams on, 30 frames a second, while somebody looks. One dream for all pages. */
@ApplicationScoped
public class Arcade {

    private static final long FRAME = 1_000_000_000L / 30; // ns
    private static final Logger LOG = Logger.getLogger("Dream");

    /** @param millis for one frame @param frames since the opening */
    public record Status(boolean ready, String problem, String device, double millis, long frames, long parameters) {
    }

    private final ConcurrentLinkedQueue<Consumer<Dream>> wishes = new ConcurrentLinkedQueue<>();
    private final CopyOnWriteArraySet<Consumer<byte[]>> watching = new CopyOnWriteArraySet<>();
    private final SplittableRandom random = new SplittableRandom();
    private volatile long gpuMillis;
    private volatile Status status = new Status(false, "", "", 0, 0, 0);
    private volatile int move;
    private volatile boolean paused;
    private volatile boolean open = true;
    private Thread sleeper;

    void start(@Observes StartupEvent event) {
        sleeper = Thread.ofPlatform().name("dream").daemon().start(() -> {
            try {
                dream();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable e) { // TornadoVM reports a missing GPU as an Error
                LOG.error("the dream is over", e);
                status = new Status(false, String.valueOf(e.getMessage()), "", 0, 0, 0);
            }
        });
    }

    void stop(@Observes ShutdownEvent event) throws InterruptedException {
        open = false;
        if (sleeper != null) {
            sleeper.join(2000);
        }
    }

    private void dream() throws Exception {
        long begin = System.nanoTime();
        try (var dream = new Dream("/dream.safetensors")) {
            dream.next(0); // compiles the network for the GPU; later frames replay it
            String device = JitnnRuntime.backend() != Backend.TORNADO ? "CPU, slowly: jitNN found no GPU" : JitnnRuntime.onMetal() ? "GPU (Metal)" : JitnnRuntime.onCuda() ? "GPU (CUDA)" : "GPU";
            gpuMillis = Start.millis();
            LOG.infof("the network dreams on the %s after %d ms", device, (System.nanoTime() - begin) / 1_000_000);
            dream.begin(Game.opening(random));
            double millis = 0;
            long next = System.nanoTime();
            status = new Status(true, "", device, 0, 0, dream.parameters());
            while (open) {
                for (var wish = wishes.poll(); wish != null; wish = wishes.poll()) {
                    wish.accept(dream);
                }
                if (!watching.isEmpty()) {
                    float[] frame;
                    if (paused) {
                        frame = dream.frame();
                    } else {
                        long start = System.nanoTime();
                        frame = dream.next(move);
                        double took = (System.nanoTime() - start) / 1e6;
                        millis = millis == 0 ? took : millis + 0.05 * (took - millis);
                    }
                    byte[] picture = picture(frame);
                    watching.forEach(page -> page.accept(picture));
                    status = new Status(true, "", device, millis, dream.frames(), dream.parameters());
                }
                next = Math.max(next + FRAME, System.nanoTime());
                Thread.sleep(Math.max(1, (next - System.nanoTime()) / 1_000_000));
            }
        }
    }

    /** Red, green and blue, a byte each, dot after dot. */
    private static byte[] picture(float[] planes) {
        int dots = planes.length / 3;
        var bytes = new byte[planes.length];
        for (int i = 0; i < dots; i++) {
            for (int c = 0; c < 3; c++) {
                bytes[3 * i + c] = (byte) (127.5f * (planes[c * dots + i] + 1) + 0.5f);
            }
        }
        return bytes;
    }

    /** @param direction -1 for left, 0, or 1 for right */
    void move(int direction) {
        move = Integer.signum(direction);
    }

    void pause(boolean on) {
        paused = on;
    }

    void begin() {
        float[] frames = Game.opening(random.split());
        wish(dream -> dream.begin(frames));
    }

    void wish(Consumer<Dream> wish) {
        if (wishes.size() < 1000) {
            wishes.add(wish);
        }
    }

    void watch(Consumer<byte[]> page) {
        watching.add(page);
    }

    void leave(Consumer<byte[]> page) {
        watching.remove(page);
        move = 0;
    }

    /** From the start of the JVM to the first result of the network; 0 until then. */
    long gpuMillis() {
        return gpuMillis;
    }

    Status status() {
        return status;
    }
}

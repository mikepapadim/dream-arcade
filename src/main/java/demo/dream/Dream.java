package demo.dream;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

import ai.beestream.jitnn.Grad;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.io.StateDict;

/** A game without rules: every frame is what the network expects to see next. Belongs to one thread, as jitNN wants it. */
final class Dream implements AutoCloseable {

    private static final int DOTS = Game.SIDE * Game.SIDE;

    private final Network network = new Network();
    private float[] past = new float[Network.PAST * Network.FRAME];
    private long frames;

    Dream(String weights) throws IOException {
        network.train(false);
        Path file = Files.createTempFile("dream", ".safetensors");
        try (var in = Dream.class.getResourceAsStream(weights)) {
            Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
            var state = StateDict.load(file);
            var parameters = network.parameters();
            for (int i = 0; i < parameters.size(); i++) {
                parameters.get(i).copyFrom(state.tensor("weights." + i).toFloatArray());
            }
        } finally {
            Files.delete(file);
        }
    }

    // tag::dream[]
    /** The next frame, from the last four and the key that is down: -1 for left, 0, or 1 for right. */
    float[] next(int move) {
        var keys = new float[Network.KEYS * DOTS];
        press(keys, 0, move);
        float[] seen = past;
        float[] frame = Grad.inference(() -> network.forward(
                Tensor.of(seen, 1, 3 * Network.PAST, Game.SIDE, Game.SIDE),
                Tensor.of(keys, 1, Network.KEYS, Game.SIDE, Game.SIDE))).toFloatArray();
        for (int i = 0; i < frame.length; i++) {
            frame[i] = Math.clamp(frame[i], -1, 1);
        }
        remember(frame);
        frames++;
        return frame;
    }

    /** All that the game ever knows is in these four frames. */
    private void remember(float[] frame) {
        var next = Arrays.copyOfRange(past, Network.FRAME, past.length + Network.FRAME);
        System.arraycopy(frame, 0, next, past.length - Network.FRAME, Network.FRAME);
        past = next;
    }
    // end::dream[]

    static void press(float[] keys, int game, int move) {
        int at = (game * Network.KEYS + move + 1) * DOTS;
        Arrays.fill(keys, at, at + DOTS, 1);
    }

    /** @param frames the four frames to dream on from */
    void begin(float[] frames) {
        past = frames.clone();
        this.frames = 0;
    }

    /** Paints a brick into all it remembers, or paints it over. @param colour 0 for none */
    void paint(int column, int row, int colour) {
        for (int i = 0; i < Network.PAST; i++) {
            for (int y = 0; y < Game.BRICK_HEIGHT - 1; y++) {
                for (int x = 0; x < 7; x++) {
                    int rgb = colour == 0 ? 0x0b1020 : Game.COLOURS[colour - 1];
                    for (int c = 0; c < 3; c++) {
                        past[((i * 3 + c) * Game.SIDE + Game.TOP + row * Game.BRICK_HEIGHT + y) * Game.SIDE + column * 8 + x] = (rgb >> 16 - 8 * c & 255) / 127.5f - 1;
                    }
                }
            }
        }
    }

    float[] frame() {
        return Arrays.copyOfRange(past, past.length - Network.FRAME, past.length);
    }

    long frames() {
        return frames;
    }

    long parameters() {
        return network.parameterCount();
    }

    @Override
    public void close() {
        network.close();
    }
}

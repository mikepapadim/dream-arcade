package demo.dream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.SplittableRandom;

import ai.beestream.jitnn.Backend;
import ai.beestream.jitnn.JitnnRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs where the demo runs: on the GPU if there is one. */
class DreamTest {

    private static final int GAMES = 10;
    private static final int MINUTE = 60 * 30; // frames
    private Dream dream;

    @BeforeEach
    void create() throws Exception {
        dream = new Dream("/dream.safetensors");
    }

    @AfterEach
    void close() {
        dream.close();
    }

    /** What is white between two rows: how much, and its middle. */
    private static float[] white(float[] frame, int from, int to) {
        int dots = Game.SIDE * Game.SIDE;
        float sum = 0;
        float x = 0;
        float y = 0;
        for (int i = from * Game.SIDE; i < to * Game.SIDE; i++) {
            float least = Math.min(frame[i], Math.min(frame[dots + i], frame[2 * dots + i]));
            float value = Math.max(0, (least + 1) / 2 - 0.35f);
            sum += value;
            x += value * (i % Game.SIDE + 0.5f);
            y += value * (i / Game.SIDE + 0.5f);
        }
        return new float[] {sum, x / sum, y / sum};
    }

    /** Follows the ball, as seen in the frame. */
    private static int play(float[] frame) {
        float[] ball = white(frame, 27, 58);
        float[] paddle = white(frame, 59, 61);
        if (ball[0] < 1 || paddle[0] < 1) {
            return 0;
        }
        float to = ball[1] - paddle[1];
        return to > 2 ? 1 : to < -2 ? -1 : 0;
    }

    private static int bricks(float[] frame) {
        int count = 0;
        int dots = Game.SIDE * Game.SIDE;
        for (int b = 0; b < Game.COLUMNS * Game.ROWS; b++) {
            int at = (Game.TOP + 1 + b / Game.COLUMNS * Game.BRICK_HEIGHT) * Game.SIDE + b % Game.COLUMNS * 8 + 3;
            count += Math.max(frame[at], Math.max(frame[dots + at], frame[2 * dots + at])) > 0.2f ? 1 : 0;
        }
        return count;
    }

    /** The promise of the demo: a minute of play in which the paddle stays, one ball flies, and bricks go but do not come back. */
    @Test
    void aMinuteStaysPlayable() {
        int playable = 0;
        for (int g = 0; g < GAMES; g++) {
            dream.begin(Game.opening(new SplittableRandom(9000 + g)));
            float[] frame = dream.frame();
            int first = bricks(frame);
            int longest = 0;
            int without = 0;
            int badPaddle = 0;
            for (int i = 0; i < MINUTE; i++) {
                frame = dream.next(play(frame));
                float ball = white(frame, 27, 58)[0];
                float paddle = white(frame, 59, 61)[0];
                without = ball > 1.5f ? 0 : without + 1; // it may be among the bricks, or on its way back
                longest = Math.max(longest, without);
                badPaddle += paddle > 6 && paddle < 25 ? 0 : 1;
            }
            int left = bricks(frame);
            boolean good = longest < 150 && badPaddle < MINUTE / 50 && left <= first;
            playable += good ? 1 : 0;
            System.out.printf("dream %d: %d bricks, then %d; at most %d frames without a ball in the open, %d with a strange paddle: %s%n", g, first, left, longest, badPaddle, good ? "playable" : "NOT playable");
        }
        assertTrue(playable >= GAMES - 1, playable + " of " + GAMES + " dreams were playable for a minute");
    }

    @Test
    void theFirstFramesAreThoseOfTheGame() {
        double sum = 0;
        for (int g = 0; g < GAMES; g++) {
            var random = new SplittableRandom(500 + g);
            var game = new Game(random);
            var frames = new float[Network.PAST * Network.FRAME];
            for (int i = 0; i < Network.PAST; i++) {
                game.step(0);
                game.draw(frames, i * Network.FRAME);
            }
            dream.begin(frames);
            var real = new float[Network.FRAME];
            for (int i = 0; i < 30; i++) {
                int move = i / 10 - 1;
                float[] dreamt = dream.next(move);
                game.step(move);
                game.draw(real, 0);
                for (int k = 0; k < real.length; k++) {
                    sum += Math.abs(dreamt[k] - real[k]) / real.length / 30 / GAMES;
                }
            }
        }
        System.out.printf("mean difference in the first second: %.4f of 2%n", sum);
        assertTrue(sum < 0.02, "difference " + sum);
    }

    @Test
    void thePaddleObeys() {
        dream.begin(Game.opening(new SplittableRandom(3)));
        float[] frame = null;
        for (int i = 0; i < 40; i++) {
            frame = dream.next(-1);
        }
        assertEquals(6, white(frame, 59, 61)[1], 1.5);
        for (int i = 0; i < 40; i++) {
            frame = dream.next(1);
        }
        assertEquals(58, white(frame, 59, 61)[1], 1.5);
    }

    @Test
    void theGpuAgreesWithPlainJava() {
        float[] opening = Game.opening(new SplittableRandom(1));
        dream.begin(opening);
        float[] here = dream.next(1);
        float[] plain = JitnnRuntime.with(Backend.REFERENCE, () -> {
            try (var other = new Dream("/dream.safetensors")) {
                other.begin(opening);
                return other.next(1);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        assertArrayEquals(plain, here, 1e-3f);
    }
}

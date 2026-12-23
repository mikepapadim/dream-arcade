package demo.dream;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

import javax.imageio.ImageIO;

import ai.beestream.jitnn.JitnnRuntime;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.io.StateDict;
import ai.beestream.jitnn.nn.optim.Adam;
import ai.beestream.jitnn.nn.optim.LRScheduler;

/**
 * Teaches the network the game, on the GPU. Not needed to run the demo. The network plays on from its own frames while the real game
 * runs beside it: so it learns to put its small mistakes right before they grow.
 */
final class Training {

    private static final int GAMES = 16;
    private static final int AHEAD = 4; // frames for one step of training
    private static final int DOTS = Game.SIDE * Game.SIDE;

    private Training() {
    }

    /** A real game, and what the network has made of it so far. */
    private static final class Pair {
        final SplittableRandom random;
        Game game;
        float[] past = new float[Network.PAST * Network.FRAME];
        double skill;
        int move;
        int age;

        Pair(long seed) {
            random = new SplittableRandom(seed);
            restart();
        }

        void restart() {
            game = new Game(random);
            skill = random.nextDouble(0.3, 1.1);
            age = 0;
            for (int i = 0; i < Network.PAST; i++) {
                game.step(play());
                game.draw(past, i * Network.FRAME);
            }
        }

        /** A player who mostly follows the ball. */
        int play() {
            if (random.nextInt(4) == 0) {
                double to = game.x + random.nextDouble(-6, 6) - game.paddle;
                move = random.nextDouble() < skill ? to > 2 ? 1 : to < -2 ? -1 : 0 : random.nextInt(-1, 2);
            }
            return move;
        }
    }

    /** @param first 1, or the step to go on from with the weights in the file */
    static void run(int first, int steps, Path result) throws Exception {
        var network = new Network();
        var weights = network.parameters();
        if (first > 1) {
            var state = StateDict.load(result);
            for (int i = 0; i < weights.size(); i++) {
                weights.get(i).copyFrom(state.tensor("weights." + i).toFloatArray());
            }
        }
        var optimizer = Adam.adamW(weights, 5e-4f, 0.01f);
        var rate = LRScheduler.warmupCosine(optimizer, Math.min(500, steps / 10), steps, 0.03f);
        System.out.printf("%,d parameters, %,d steps%n", network.parameterCount(), steps);
        var pairs = IntStream.range(0, GAMES).mapToObj(i -> new Pair(100 + i)).toArray(Pair[]::new);
        for (int step = 1; step < first; step++) {
            rate.step();
        }
        double sum = 0;
        long start = System.nanoTime();
        for (int step = first; step <= steps; step++) {
            var past = new float[GAMES * Network.PAST * Network.FRAME];
            var keys = new float[AHEAD][GAMES * Network.KEYS * DOTS];
            var real = new float[AHEAD][GAMES * Network.FRAME];
            var weight = new float[AHEAD][GAMES * Network.FRAME];
            IntStream.range(0, GAMES).parallel().forEach(g -> {
                var pair = pairs[g];
                System.arraycopy(pair.past, 0, past, g * pair.past.length, pair.past.length);
                var before = new float[Network.FRAME];
                pair.game.draw(before, 0);
                for (int t = 0; t < AHEAD; t++) {
                    int move = pair.play();
                    pair.game.step(move);
                    pair.game.draw(real[t], g * Network.FRAME);
                    Dream.press(keys[t], g, move);
                    for (int i = 0; i < Network.FRAME; i++) { // what moves is small, and matters most
                        float now = real[t][g * Network.FRAME + i];
                        weight[t][g * Network.FRAME + i] = Math.abs(now - before[i]) > 0.05f ? 12 : 1;
                        before[i] = now;
                    }
                }
            });
            // tag::training[]
            Tensor seen = Tensor.of(past, GAMES, 3 * Network.PAST, Game.SIDE, Game.SIDE); // its own frames, not those of the game
            Tensor loss = null;
            for (int t = 0; t < AHEAD; t++) {
                Tensor next = network.forward(seen, Tensor.of(keys[t], GAMES, Network.KEYS, Game.SIDE, Game.SIDE));
                Tensor wrong = next.sub(frames(real[t])).square().mul(frames(weight[t])).mean();
                loss = loss == null ? wrong : loss.add(wrong);
                seen = Tensor.cat(1, seen.narrow(1, 3, 3 * (Network.PAST - 1)), next);
            }
            loss.backward(); // through all the frames it made up
            optimizer.clipGradNorm(1f);
            optimizer.step();
            JitnnRuntime.sync(loss, seen); // now it all runs, as one GPU plan
            sum += loss.item();
            // end::training[]
            float[] after = seen.toFloatArray();
            optimizer.zeroGrad();
            rate.step();
            float[] last = real[AHEAD - 1];
            for (int g = 0; g < GAMES; g++) {
                var pair = pairs[g];
                System.arraycopy(after, g * pair.past.length, pair.past, 0, pair.past.length);
                for (int i = 0; i < pair.past.length; i++) {
                    pair.past[i] = Math.clamp(pair.past[i], -1, 1);
                }
                pair.age += AHEAD;
                // once the ball is elsewhere, the real game has nothing more to teach
                if (lost(pair.past, last, g) || pair.game.cleared() || pair.age > 2000 || pair.random.nextInt(200) == 0) {
                    pair.restart();
                }
            }
            int report = Math.max(1, Math.min(250, steps / 5));
            if (step % report == 0) {
                double age = IntStream.range(0, GAMES).mapToDouble(g -> pairs[g].age).average().orElse(0);
                System.out.printf("step %,d: loss %.5f, %.0f frames old, %.0f ms a step%n", step, sum / report, age, (System.nanoTime() - start) / 1e6 / report);
                sum = 0;
                show(after, last, result.resolveSibling("training.png"));
                save(weights, result);
                start = System.nanoTime();
            }
        }
        save(weights, result);
        System.out.println("saved " + result.toAbsolutePath());
    }

    /** Whether the brightest difference of the last frame is large: a ball that is missing, or one too many. */
    private static boolean lost(float[] past, float[] real, int g) {
        int at = (Network.PAST - 1) * Network.FRAME;
        double wrong = 0;
        for (int i = 0; i < Network.FRAME; i++) {
            double d = past[at + i] - real[g * Network.FRAME + i];
            wrong += Math.abs(d) > 0.3 ? d * d : 0; // a faint ripple over the whole frame is not a lost ball
        }
        return wrong > 25; // a ball is about 7 dots of 3 colours, and 4 for each
    }

    private static Tensor frames(float[] values) {
        return Tensor.of(values, GAMES, 3, Game.SIDE, Game.SIDE);
    }

    /** Above what the network made up, below what happened. */
    private static void show(float[] dreamt, float[] real, Path file) throws IOException {
        int count = 10;
        var image = new BufferedImage(count * (Game.SIDE + 2), 2 * (Game.SIDE + 2), BufferedImage.TYPE_INT_RGB);
        for (int g = 0; g < count; g++) {
            int at = (g * Network.PAST + Network.PAST - 1) * Network.FRAME;
            for (int i = 0; i < DOTS; i++) {
                image.setRGB(g * (Game.SIDE + 2) + i % Game.SIDE, i / Game.SIDE, colour(dreamt, at + i));
                image.setRGB(g * (Game.SIDE + 2) + i % Game.SIDE, Game.SIDE + 2 + i / Game.SIDE, colour(real, g * Network.FRAME + i));
            }
        }
        ImageIO.write(image, "png", file.toFile());
    }

    private static int colour(float[] frames, int at) {
        int colour = 0;
        for (int c = 0; c < 3; c++) {
            colour = colour << 8 | (int) (127.5f * (1 + Math.clamp(frames[at + c * DOTS], -1, 1)));
        }
        return colour;
    }

    private static void save(List<Tensor> weights, Path file) throws IOException {
        var values = weights.stream().map(Tensor::toFloatArray).toList(); // all before the first is halved: reading runs what is recorded
        var half = new Tensor[values.size()];
        for (int i = 0; i < half.length; i++) {
            half[i] = Tensor.of(values.get(i), weights.get(i).shape().dims()).half();
        }
        JitnnRuntime.sync(half);
        var state = new StateDict();
        for (int i = 0; i < half.length; i++) {
            state.put("weights." + i, half[i]);
        }
        state.save(file);
    }
}

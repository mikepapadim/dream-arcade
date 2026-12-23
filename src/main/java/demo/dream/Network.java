package demo.dream;

import ai.beestream.jitnn.F;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.nn.Conv2d;
import ai.beestream.jitnn.nn.GroupNorm;
import ai.beestream.jitnn.nn.Module;

/** Sees the last four frames and the key that is down, and says what the next frame looks like. A small U-Net in jitNN. */
final class Network extends Module {

    static final int PAST = 4; // frames
    static final int FRAME = 3 * Game.SIDE * Game.SIDE; // numbers
    static final int KEYS = 3; // left, none, right

    // tag::network[]
    private final Conv2d in = child(new Conv2d(4 * (3 * PAST + KEYS), 64, 3, 1, 1, 1));
    private final Block fine = child(new Block(64, 64, 10));
    private final Conv2d to16 = child(new Conv2d(64, 128, 3, 2, 1, 2));
    private final Block middle = child(new Block(128, 128, 20));
    private final Conv2d to8 = child(new Conv2d(128, 192, 3, 2, 1, 3));
    private final Block coarse = child(new Block(192, 192, 30));
    private final Block whole = child(new Block(192, 192, 40));
    private final Block up16 = child(new Block(192 + 128, 128, 50));
    private final Block up32 = child(new Block(128 + 64, 64, 60));
    private final GroupNorm norm = child(new GroupNorm(8, 64, 1e-5f, true));
    private final Conv2d out = child(new Conv2d(64, 4 * 3, 3, 1, 1, 4));

    /**
     * @param past games x 12 x 64 x 64: four frames, the oldest first
     * @param keys games x 3 x 64 x 64: ones for the key that is down
     */
    Tensor forward(Tensor past, Tensor keys) {
        Tensor x32 = fine.forward(in.forward(F.spaceToDepth(Tensor.cat(1, past, keys), 2)));
        Tensor x16 = middle.forward(to16.forward(x32));
        Tensor y = whole.forward(coarse.forward(to8.forward(x16)));
        y = up16.forward(Tensor.cat(1, twice(y), x16));
        y = up32.forward(Tensor.cat(1, twice(y), x32));
        Tensor change = F.depthToSpace(out.forward(norm.forward(y).silu()), 2, "DCR");
        return past.narrow(1, 3 * (PAST - 1), 3).add(change); // most of a frame stays as it was
    }
    // end::network[]

    private static Tensor twice(Tensor x) {
        return F.interpolate(x, 2 * x.dim(2), 2 * x.dim(3), false, false);
    }

    /** Two convolutions and a way around them. */
    private static final class Block extends Module {
        private final GroupNorm first;
        private final Conv2d one;
        private final GroupNorm second;
        private final Conv2d two;
        private final Conv2d around;

        Block(int in, int out, long seed) {
            first = child(new GroupNorm(8, in, 1e-5f, true));
            one = child(new Conv2d(in, out, 3, 1, 1, seed));
            second = child(new GroupNorm(8, out, 1e-5f, true));
            two = child(new Conv2d(out, out, 3, 1, 1, seed + 1));
            around = in == out ? null : child(new Conv2d(in, out, 1, 1, 0, seed + 2));
        }

        @Override
        public Tensor forward(Tensor x) {
            Tensor y = one.forward(first.forward(x).silu());
            return two.forward(second.forward(y).silu()).add(around == null ? x : around.forward(x));
        }
    }

    @Override
    public Tensor forward(Tensor x) {
        throw new UnsupportedOperationException("needs the keys too");
    }
}

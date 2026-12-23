package demo.dream;

import java.util.SplittableRandom;

/**
 * The real game: a ball, a paddle and bricks on 64 x 64 dots. The network learned by watching it.
 * The demo takes the first four frames from it and never asks it again.
 */
final class Game {

    static final int SIDE = 64;
    static final int COLUMNS = 8;
    static final int ROWS = 5;
    static final int TOP = 6; // of the bricks
    static final int BRICK_HEIGHT = 4; // with a gap of one dot, as in the width of 8
    static final int[] COLOURS = {0xff5d73, 0xff9f45, 0xffd84d, 0x5fe08a, 0x4cc9ff, 0xb18cff};
    static final int PADDLE = 0xf2f6ff;
    static final int BALL = 0xffffff;
    private static final int GROUND = 0x0b1020;
    private static final float FLOOR = 59; // top of the paddle
    private static final float HALF = 6; // of the paddle
    private static final float RADIUS = 1.5f;
    private static final float SPEED = 1.7f; // dots a frame

    /** 0 where there is no brick, else a colour, counted from 1. */
    final int[] bricks = new int[COLUMNS * ROWS];
    float paddle = SIDE / 2f;
    float x;
    float y;
    float dx;
    float dy;

    Game(SplittableRandom random) {
        double full = random.nextDouble(0.3, 1);
        boolean stripes = random.nextBoolean();
        for (int i = 0; i < bricks.length; i++) {
            bricks[i] = random.nextDouble() < full ? 1 + (stripes ? i / COLUMNS : random.nextInt(COLOURS.length)) : 0;
        }
        paddle = (float) random.nextDouble(HALF, SIDE - HALF);
        x = (float) random.nextDouble(6, SIDE - 6);
        y = (float) random.nextDouble(30, 50);
        aim((float) random.nextDouble(-1, 1), random.nextBoolean());
    }

    /** @param side from -1, far left, to 1 */
    private void aim(float side, boolean up) {
        double angle = side * 1.0; // radians from straight up
        dx = (float) (SPEED * Math.sin(angle));
        dy = (float) (SPEED * Math.cos(angle)) * (up ? -1 : 1);
    }

    /** One frame. @param move -1 for left, 0, or 1 for right */
    void step(int move) {
        paddle = Math.clamp(paddle + 2 * move, HALF, SIDE - HALF);
        x += dx;
        if (x < RADIUS || x > SIDE - RADIUS) {
            dx = -dx;
            x = Math.clamp(x, RADIUS, SIDE - RADIUS);
        } else if (hit()) {
            dx = -dx;
            x += dx;
        }
        y += dy;
        if (y < RADIUS) {
            dy = -dy;
            y = RADIUS;
        } else if (hit()) {
            dy = -dy;
            y += dy;
        } else if (dy > 0 && y > FLOOR - RADIUS && y < FLOOR + 2 && Math.abs(x - paddle) < HALF + RADIUS) {
            aim((x - paddle) / (HALF + RADIUS), true);
            y = FLOOR - RADIUS;
        } else if (y > SIDE + 3) { // missed: a new ball from the middle, towards the paddle
            x = SIDE / 2f;
            y = 34;
            aim((paddle - SIDE / 2f) / SIDE, false);
        }
    }

    /** Four frames to dream on from. */
    static float[] opening(SplittableRandom random) {
        var game = new Game(random);
        var frames = new float[Network.PAST * Network.FRAME];
        for (int i = 0; i < Network.PAST; i++) {
            game.step(0);
            game.draw(frames, i * Network.FRAME);
        }
        return frames;
    }

    private boolean hit() {
        int column = (int) (x / 8);
        int row = Math.floorDiv((int) Math.floor(y) - TOP, BRICK_HEIGHT);
        if (row < 0 || row >= ROWS || column < 0 || column >= COLUMNS || bricks[row * COLUMNS + column] == 0) {
            return false;
        }
        bricks[row * COLUMNS + column] = 0;
        return true;
    }

    boolean cleared() {
        for (int brick : bricks) {
            if (brick != 0) {
                return false;
            }
        }
        return true;
    }

    /** Red, green and blue, plane after plane, from -1 to 1. */
    void draw(float[] to, int at) {
        for (int i = 0; i < SIDE * SIDE; i++) {
            int px = i % SIDE;
            int py = i / SIDE;
            int colour = GROUND;
            int row = Math.floorDiv(py - TOP, BRICK_HEIGHT);
            if (row >= 0 && row < ROWS && bricks[row * COLUMNS + px / 8] != 0 && px % 8 != 7 && (py - TOP) % BRICK_HEIGHT != BRICK_HEIGHT - 1) {
                colour = COLOURS[bricks[row * COLUMNS + px / 8] - 1];
            }
            // soft edges tell where between two dots things are
            float bar = py >= FLOOR && py < FLOOR + 2 ? Math.clamp(HALF + 0.5f - Math.abs(px + 0.5f - paddle), 0, 1) : 0;
            float ball = Math.clamp(RADIUS + 0.5f - (float) Math.hypot(px + 0.5 - x, py + 0.5 - y), 0, 1);
            for (int c = 0; c < 3; c++) {
                int shift = 16 - 8 * c;
                float value = colour >> shift & 255;
                value += bar * ((PADDLE >> shift & 255) - value);
                value += ball * ((BALL >> shift & 255) - value);
                to[at + c * SIDE * SIDE + i] = value / 127.5f - 1;
            }
        }
    }
}

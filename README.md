# Dream Arcade

Play a game that does not exist. No code moves the ball, breaks the bricks or draws the paddle: a neural network looks at the last four
frames and the key you hold, and imagines the next one. It does so 30 times a second, and you play in what it makes up.

It is all Java, in one process, the training too. The network is made with [jitNN](https://github.com/beestream-ai/jitNN).
[TornadoVM](https://github.com/beehive-lab/TornadoVM) compiles it for the GPU while the program runs, and a [Quarkus](https://quarkus.io)
server puts it on a page.

![A brick game, imagined frame by frame; bricks are painted into it and the ball breaks them](media/dream-arcade.gif)

[The same as a video](media/dream-arcade.mp4)

## Run it

With [JBang](https://www.jbang.dev), without cloning anything:

```bash
jbang dream@mikepapadim/dream-arcade
```

Or from a clone:

```bash
git clone https://github.com/mikepapadim/dream-arcade && cd dream-arcade
jbang dream
```

Then open http://localhost:8090. The trained network is in this repository, 5.3 MB. TornadoVM comes from Maven Central; there is no SDK to install.

You need Linux x86-64, an NVIDIA GPU and its driver, and the CUDA toolkit 12.6 or newer. JBang fetches JDK 25 if you do not have it.

**Mac:** the Metal driver for Apple silicon is included, but nobody has run this demo on a Mac yet.
[MAC_TESTING.md](MAC_TESTING.md) lists what is left to test.

`PORT` changes the port. The server listens on localhost only.

### Start faster with Leyden

```bash
./run.sh
```

The first run builds the demo and records an [AOT cache](https://openjdk.org/jeps/514). Later runs start from that cache. It needs
JDK 25 on the `PATH` or in `JAVA_HOME`. `./run.sh --plain` starts without the cache.

| Median of 5 starts, RTX 3070, JDK 25.0.2 | Without | With |
|---|---:|---:|
| The page answers | @PLAINPAGE@ | @AOTPAGE@ |
| The first frame is imagined | @PLAINGPU@ | @AOTGPU@ |

The page shows these times for its own start. The kernels are still compiled for the GPU at each start; the cache does not cover them.

## Try

1. **Hold the left or right arrow key.** The paddle obeys, because in all the games that the network saw, it did.
2. **Paint bricks** on the upper part of the screen. No game is told about them, and still the ball breaks them.
3. **Play by itself** lets the computer hold the keys.
4. **Wait.** The dream gets grainy after a while, and sometimes the ball fades and comes back. **New dream** starts afresh.
5. **Show the code.**

## How it works

1. **The network** is a small U-Net with 2.75 million weights, in [`Network`](src/main/java/demo/dream/Network.java). Four frames of
   64 x 64 dots and the key go in, one frame comes out. That takes 2 to 5 ms on an RTX 3070.
2. **The dream** is a loop: the new frame joins the last four, the oldest is forgotten. These frames are all that the "game" ever knows, see
   [`Dream`](src/main/java/demo/dream/Dream.java).
3. **The teacher** is a real brick game, [`Game`](src/main/java/demo/dream/Game.java). While you play, it is used only for the four frames
   that a dream starts from.
4. **The training** is in [`Training`](src/main/java/demo/dream/Training.java): 20,000 steps, about half an hour on an RTX 3070. A network
   that learns only from perfect frames falls apart as soon as it sees its own. So here it plays on from its own frames while the real game
   runs beside it, and learns to put its small mistakes right.

To train it yourself, see `--train` in [`Main`](src/main/java/demo/dream/Main.java).

## Tests

`./mvnw package` runs them; they need the GPU. One plays ten dreams for a minute each and checks that there is still a ball to hit and a paddle to hit it with.
Another compares the GPU with plain Java.

## License

The code and the weights are under the [Apache License 2.0](LICENSE). The network learned from the game in this repository and from nothing else.

The idea of playing inside a network is from [World Models](https://worldmodels.github.io/) by Ha and Schmidhuber (2018) and
[GameNGen](https://gamengen.github.io/) by Valevski and others (2024); no code is from there.

See also [Learn to Walk](https://github.com/mikepapadim/learn-to-walk): creatures that teach themselves to walk.

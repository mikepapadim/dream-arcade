package demo.dream;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import io.quarkus.websockets.next.OnClose;
import io.quarkus.websockets.next.OnOpen;
import io.quarkus.websockets.next.OnTextMessage;
import io.quarkus.websockets.next.WebSocket;
import io.quarkus.websockets.next.WebSocketConnection;
import io.vertx.core.buffer.Buffer;
import jakarta.inject.Inject;

/** Sends the page each frame, and takes the keys. */
@WebSocket(path = "/dream")
public class ArcadeSocket {

    private static final Map<String, Consumer<byte[]>> PAGES = new ConcurrentHashMap<>();

    @Inject
    Arcade arcade;

    @OnOpen
    void open(WebSocketConnection connection) {
        var busy = new AtomicBoolean();
        Consumer<byte[]> page = frame -> {
            if (busy.compareAndSet(false, true)) { // a slow page misses some
                connection.sendBinary(Buffer.buffer(frame)).subscribe().with(done -> busy.set(false), failed -> busy.set(false));
            }
        };
        PAGES.put(connection.id(), page);
        arcade.watch(page);
    }

    @OnClose
    void close(WebSocketConnection connection) {
        var page = PAGES.remove(connection.id());
        if (page != null) {
            arcade.leave(page);
        }
    }

    /** key -1, 0 or 1; pause 0 or 1; begin; paint column row colour, where colour 0 takes the brick away. */
    @OnTextMessage
    void act(String message) {
        String[] word = message.split(" ");
        try {
            switch (word[0]) {
                case "key" -> arcade.move(Integer.parseInt(word[1]));
                case "pause" -> arcade.pause(word[1].equals("1"));
                case "begin" -> arcade.begin();
                case "paint" -> {
                    int column = Math.clamp(Integer.parseInt(word[1]), 0, Game.COLUMNS - 1);
                    int row = Math.clamp(Integer.parseInt(word[2]), 0, Game.ROWS - 1);
                    int colour = Math.clamp(Integer.parseInt(word[3]), 0, Game.COLOURS.length);
                    arcade.wish(dream -> dream.paint(column, row, colour));
                }
                default -> {
                }
            }
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            // not something that can be done
        }
    }
}

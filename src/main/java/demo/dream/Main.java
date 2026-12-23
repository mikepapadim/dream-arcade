package demo.dream;

import java.nio.file.Path;
import java.util.List;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.annotations.QuarkusMain;

@QuarkusMain
public class Main {

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        boolean train = List.of(args).contains("--train");
        System.setProperty("tornado.device.memory", System.getenv().getOrDefault("GPU_MEMORY", train ? "6GB" : "1GB"));
        if (train) {
            int steps = Integer.parseInt(System.getenv().getOrDefault("STEPS", "16000"));
            Training.run(steps, Path.of("dream.safetensors").toAbsolutePath());
            System.exit(0);
        }
        Quarkus.run(args);
    }
}

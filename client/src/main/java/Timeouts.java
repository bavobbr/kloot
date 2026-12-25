import dev.bavon.orbit.RequestWindow;
import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.Properties;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Timeouts {
    // Outer limits include setup time. Keep the Go launcher between these two.
    static final Duration WORKER_LIMIT = RequestWindow.MAX.plusSeconds(90);
    static final Duration HOOK_LIMIT = RequestWindow.MAX.plusSeconds(150);
    static final Path FILE = Kloot.HOME.resolve("timeouts.properties");

    static void initialize() throws IOException {
        try {
            Files.writeString(FILE, """
                # Whole minutes from 1 through 30. Applies to new requests immediately.
                questionMinutes=15
                commandMinutes=5
                # Service only: off, blocked or all. Delay in seconds (0-999).
                wrapUpMode=off
                wrapUpDelaySeconds=15
                """, UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException keepUserSettings) { }
    }

    static Duration read(Path path, boolean command) throws IOException {
        var values = new Properties();
        try (var reader = Files.newBufferedReader(path, UTF_8)) {
            values.load(reader);
        } catch (NoSuchFileException missing) {
            // Older installations use the same defaults.
        }
        String key = command ? "commandMinutes" : "questionMinutes";
        String value = values.getProperty(key, command ? "5" : "15").strip();
        if (!value.matches("[0-9]{1,2}") || Integer.parseInt(value) < 1 ||
                Integer.parseInt(value) > RequestWindow.MAX.toMinutes())
            throw new IOException("Invalid " + key + " in timeouts.properties");
        return Duration.ofMinutes(Integer.parseInt(value));
    }
}

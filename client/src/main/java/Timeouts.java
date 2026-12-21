import dev.bavon.orbit.RequestWindow;
import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Timeouts {
    // Outer limits include setup time. Keep the Go launcher between these two.
    static final int WORKER_SECONDS = RequestWindow.MAX_SECONDS + 90;
    static final int HOOK_SECONDS = RequestWindow.MAX_SECONDS + 150;
    static final Path FILE = Kloot.HOME.resolve("timeouts.properties");

    static void initialize() throws IOException {
        try {
            Files.writeString(FILE, """
                # Whole minutes from 1 through 30. Applies to new requests immediately.
                questionMinutes=15
                commandMinutes=5
                """, UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (FileAlreadyExistsException keepUserSettings) { }
    }

    static int seconds(Path path, boolean command) throws IOException {
        var values = new Properties();
        try (var reader = Files.newBufferedReader(path, UTF_8)) {
            values.load(reader);
        } catch (NoSuchFileException missing) {
            // Older installations use the same defaults.
        }
        String key = command ? "commandMinutes" : "questionMinutes";
        String value = values.getProperty(key, command ? "5" : "15").strip();
        if (!value.matches("[0-9]{1,2}") || Integer.parseInt(value) < 1 ||
                Integer.parseInt(value) > RequestWindow.MAX_MINUTES)
            throw new IOException("Invalid " + key + " in timeouts.properties");
        return Integer.parseInt(value) * 60;
    }
}

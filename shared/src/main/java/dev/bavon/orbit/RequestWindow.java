package dev.bavon.orbit;

import java.time.Duration;

/** Upper bound for authenticated messages, including delayed dismissals. */
public final class RequestWindow {
    private RequestWindow() {}
    public static final Duration MAX = Duration.ofMinutes(30);
    public static final Duration WITH_CLOCK_SKEW = MAX.plusSeconds(5);
}

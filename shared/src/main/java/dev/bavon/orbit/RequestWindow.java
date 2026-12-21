package dev.bavon.orbit;

/** Upper bound for authenticated messages, including delayed dismissals. */
public final class RequestWindow {
    private RequestWindow() {}
    public static final int MAX_MINUTES = 30;
    public static final int MAX_SECONDS = MAX_MINUTES * 60;
    public static final long MAX_MILLIS = MAX_SECONDS * 1000L;
    public static final long WITH_CLOCK_SKEW = MAX_MILLIS + 5000L;
}

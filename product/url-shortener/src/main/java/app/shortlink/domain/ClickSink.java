package app.shortlink.domain;

/** Port: where captured clicks go. Implementations must never block the caller. */
public interface ClickSink {

    /**
     * Hands a click over for asynchronous storage without blocking.
     *
     * @return false if the click was dropped (the drop is already counted)
     */
    boolean offer(ClickEvent event);

    /** Counts clicks that were lost before or after reaching the sink. */
    void dropped(long count);
}

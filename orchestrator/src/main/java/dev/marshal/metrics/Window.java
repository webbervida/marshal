package dev.marshal.metrics;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** A half-open time window {@code [from, to)}; {@code to} is never before {@code from}. */
public record Window(Instant from, Instant to) {

    public Window {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("window ends before it starts: " + from + " .. " + to);
        }
    }

    public Duration length() {
        return Duration.between(from, to);
    }

    /** The part of this window inside {@code other}, if any. */
    Window clip(Window other) {
        Instant f = from.isAfter(other.from) ? from : other.from;
        Instant t = to.isBefore(other.to) ? to : other.to;
        return t.isAfter(f) ? new Window(f, t) : null;
    }

    /** Sorted, non-overlapping windows covering exactly the instants covered by {@code windows}. */
    static List<Window> union(Collection<Window> windows) {
        List<Window> sorted =
                windows.stream().sorted(Comparator.comparing(Window::from)).toList();
        List<Window> out = new ArrayList<>();
        for (Window w : sorted) {
            if (!out.isEmpty() && !w.from.isAfter(out.getLast().to)) {
                Window last = out.removeLast();
                out.add(new Window(last.from, w.to.isAfter(last.to) ? w.to : last.to));
            } else {
                out.add(w);
            }
        }
        return out;
    }

    /** Total time covered by {@code windows}, counting overlapping stretches once. */
    static Duration covered(Collection<Window> windows) {
        return union(windows).stream().map(Window::length).reduce(Duration.ZERO, Duration::plus);
    }

    /** Time inside {@code within} that is covered by {@code windows}, counting overlaps once. */
    static Duration coveredWithin(Collection<Window> windows, Window within) {
        return covered(windows.stream()
                .map(w -> w.clip(within))
                .filter(Objects::nonNull)
                .toList());
    }
}

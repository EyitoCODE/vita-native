package dev.vitanative.library;

import java.util.Collections;
import java.util.List;
import java.util.stream.Collector;
import java.util.stream.Collectors;

/** Stream.toList() needs API 34. Preserve an unmodifiable result on Android 11 too. */
final class StreamLists {
    private StreamLists() {}

    static <T> Collector<T, ?, List<T>> immutable() {
        return Collectors.collectingAndThen(Collectors.toList(), Collections::unmodifiableList);
    }
}

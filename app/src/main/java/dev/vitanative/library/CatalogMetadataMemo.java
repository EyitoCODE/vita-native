package dev.vitanative.library;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Bounded, one-catalog-pass memo of presentation-only metadata, not source authorization. */
final class CatalogMetadataMemo<K,V> {
    static final int LIMIT=256;
    interface Reader<V> { V read() throws IOException; }
    private final Map<K,V> values=new HashMap<>();
    V get(K key,Reader<V> loader) throws IOException {
        return get(key,loader,value->true);
    }
    V get(K key,Reader<V> loader,java.util.function.Predicate<V> cacheable) throws IOException {
        V found=values.get(key);
        if(found!=null)return found;
        V value=loader.read(); // no negative cache; unavailable reads can be retried
        if(value!=null&&values.size()<LIMIT&&cacheable.test(value))values.put(key,value);
        return value;
    }
}

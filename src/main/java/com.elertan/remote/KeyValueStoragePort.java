package com.elertan.remote;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

public interface KeyValueStoragePort<K, V> extends AutoCloseable {

    CompletableFuture<V> read(K key);

    CompletableFuture<Map<K, V>> readAll();

    CompletableFuture<Void> update(K key, V value);

    /**
     * Stores the value only if the key has no value yet.
     *
     * @return the value that is stored afterwards: the given one, or the one that already existed
     */
    CompletableFuture<V> createIfAbsent(K key, V value);

    CompletableFuture<Void> updateAll(Map<K, V> map);

    CompletableFuture<Void> delete(K key);

    void addListener(Listener<K, V> listener);

    void removeListener(Listener<K, V> listener);

    interface Listener<K, V> {

        void onFullUpdate(Map<K, V> map);

        void onUpdate(K key, V value);

        void onDelete(K key);
    }
}

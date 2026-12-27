package com.elertan.data;

import com.elertan.ExcludedItemIds;
import com.elertan.models.UnlockedItem;
import com.elertan.remote.KeyValueStoragePort;
import com.elertan.remote.StorageService;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class UnlockedItemsDataProvider extends AbstractDataProvider {

    private final ConcurrentLinkedQueue<UnlockedItemsMapListener> unlockedItemsMapListeners = new ConcurrentLinkedQueue<>();

    @Inject
    private StorageService storageService;

    private KeyValueStoragePort<Integer, UnlockedItem> keyValueStoragePort;
    private KeyValueStoragePort.Listener<Integer, UnlockedItem> storagePortListener;
    private ConcurrentHashMap<Integer, UnlockedItem> unlockedItemsMap;

    @Override
    protected StorageService getStorageService() {
        return storageService;
    }

    @Override
    public void startUp() throws Exception {
        storagePortListener = new KeyValueStoragePort.Listener<Integer, UnlockedItem>() {
            @Override
            public void onFullUpdate(Map<Integer, UnlockedItem> map) {
                if (unlockedItemsMap == null) {
                    return;
                }
                unlockedItemsMap = new ConcurrentHashMap<>(map);
                unlockedItemsMap.keySet().removeAll(ExcludedItemIds.IDS);
                notifyListenersOnFullUpdate();
            }

            @Override
            public void onUpdate(Integer key, UnlockedItem newUnlockedItem) {
                if (unlockedItemsMap == null) {
                    return;
                }
                unlockedItemsMap.put(key, newUnlockedItem);

                for (UnlockedItemsMapListener listener : unlockedItemsMapListeners) {
                    try {
                        listener.onUpdate(newUnlockedItem);
                    } catch (Exception ex) {
                        log.error("unlockedItemUpdateListener: onUpdate", ex);
                    }
                }
            }

            @Override
            public void onDelete(Integer key) {
                if (unlockedItemsMap == null) {
                    return;
                }
                UnlockedItem unlockedItem = unlockedItemsMap.remove(key);
                // Already removed locally, e.g. by removeExcludedItems()
                if (unlockedItem == null) {
                    return;
                }

                for (UnlockedItemsMapListener listener : unlockedItemsMapListeners) {
                    try {
                        listener.onDelete(unlockedItem);
                    } catch (Exception ex) {
                        log.error("unlockedItemDeleteListener: onDelete", ex);
                    }
                }
            }
        };
        super.startUp();
    }

    @Override
    protected void onRemoteStorageReady() {
        keyValueStoragePort = storageService.getUnlockedItemsStoragePort();
        keyValueStoragePort.addListener(storagePortListener);

        keyValueStoragePort.readAll().whenComplete((map, throwable) -> {
            if (throwable != null) {
                log.error("UnlockedItemDataProvider storageport read all failed", throwable);
                return;
            }
            unlockedItemsMap = new ConcurrentHashMap<>(map);
            removeExcludedItems();
            log.debug("UnlockedItemDataProvider initialized with {} items", unlockedItemsMap.size());
            setState(State.Ready);
        });
    }

    @Override
    protected void onRemoteStorageNotReady() {
        unlockedItemsMap = null;
        if (keyValueStoragePort != null) {
            keyValueStoragePort.removeListener(storagePortListener);
            keyValueStoragePort = null;
        }
    }

    // Excluded items could be unlocked by older plugin versions
    private void removeExcludedItems() {
        for (Integer itemId : ExcludedItemIds.IDS) {
            if (unlockedItemsMap.remove(itemId) == null) {
                continue;
            }
            log.debug("Removing excluded unlocked item with id {}", itemId);
            keyValueStoragePort.delete(itemId).whenComplete((__, throwable) -> {
                if (throwable != null) {
                    log.error("Failed to remove excluded unlocked item with id {}", itemId, throwable);
                }
            });
        }
    }

    public Map<Integer, UnlockedItem> getUnlockedItemsMap() {
        if (unlockedItemsMap == null) {
            return null;
        }
        return Collections.unmodifiableMap(unlockedItemsMap);
    }

    public void addUnlockedItemsMapListener(UnlockedItemsMapListener listener) {
        unlockedItemsMapListeners.add(listener);
    }

    public void removeUnlockedItemsMapListener(UnlockedItemsMapListener listener) {
        unlockedItemsMapListeners.remove(listener);
    }

    /**
     * Unlocks the item, unless there already is an unlock for it. In that case the existing unlock
     * is kept.
     *
     * @return the unlock that is stored afterwards: the given one, or the one that already existed
     */
    public CompletableFuture<UnlockedItem> addUnlockedItem(UnlockedItem unlockedItem) {
        if (getState().get() != State.Ready) {
            CompletableFuture<UnlockedItem> future = new CompletableFuture<>();
            future.completeExceptionally(new IllegalStateException("State is not ready"));
            return future;
        }
        // Add it before the write completes, so the same item is not unlocked again in the meantime
        UnlockedItem existingItem = unlockedItemsMap.putIfAbsent(unlockedItem.getId(), unlockedItem);
        if (existingItem != null) {
            return CompletableFuture.completedFuture(existingItem);
        }
        return keyValueStoragePort.createIfAbsent(unlockedItem.getId(), unlockedItem)
            .whenComplete((storedItem, throwable) -> settleUnlockedItem(unlockedItem, storedItem));
    }

    // storedItem is null when the write failed: the item is then removed, so it can be tried again
    private void settleUnlockedItem(UnlockedItem addedItem, UnlockedItem storedItem) {
        ConcurrentHashMap<Integer, UnlockedItem> map = unlockedItemsMap;
        if (map == null) {
            return;
        }
        // Compare by reference: a different instance came from storage and is newer
        map.computeIfPresent(
            addedItem.getId(),
            (__, current) -> current == addedItem ? storedItem : current
        );
        if (!addedItem.equals(storedItem)) {
            log.debug("Unlock of item with id {} was not stored, stored is: {}", addedItem.getId(), storedItem);
            notifyListenersOnFullUpdate();
        }
    }

    private void notifyListenersOnFullUpdate() {
        for (UnlockedItemsMapListener listener : unlockedItemsMapListeners) {
            try {
                listener.onFullUpdate();
            } catch (Exception ex) {
                log.error("unlockedItemFullUpdateListener: onFullUpdate", ex);
            }
        }
    }

    public CompletableFuture<Void> removeUnlockedItemById(int itemId) {
        if (getState().get() != State.Ready) {
            CompletableFuture<Void> future = new CompletableFuture<>();
            future.completeExceptionally(new IllegalStateException("State is not ready"));
            return future;
        }
        return keyValueStoragePort.delete(itemId);
    }

    public interface UnlockedItemsMapListener {
        void onUpdate(UnlockedItem unlockedItem);
        void onDelete(UnlockedItem unlockedItem);

        /** The map was synchronized with storage. This is not a new unlock. */
        default void onFullUpdate() {
        }
    }
}

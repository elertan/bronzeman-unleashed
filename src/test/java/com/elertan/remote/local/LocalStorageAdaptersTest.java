package com.elertan.remote.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.elertan.remote.KeyValueStoragePort;
import com.elertan.remote.local.LocalStorageAdapters.InMemoryKeyValueStorageAdapter;
import com.elertan.remote.local.LocalStorageAdapters.JsonFileKeyValueStorageAdapter;
import com.google.gson.Gson;
import java.io.File;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LocalStorageAdaptersTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void fileAdapterKeepsExistingValue() throws Exception {
        File file = new File(folder.getRoot(), "items.json");
        try (KeyValueStoragePort<Integer, String> port = fileAdapter(file)) {
            assertKeepsExistingValue(port);
        }
        try (KeyValueStoragePort<Integer, String> reopened = fileAdapter(file)) {
            assertEquals("first", reopened.read(1).get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    public void inMemoryAdapterKeepsExistingValue() throws Exception {
        try (KeyValueStoragePort<Integer, String> port = new InMemoryKeyValueStorageAdapter<>()) {
            assertKeepsExistingValue(port);
        }
    }

    @Test
    public void failedFileWriteCanBeTriedAgain() throws Exception {
        // A file at the place of the parent directory makes the write fail
        File parent = folder.newFile("parent");
        File file = new File(parent, "items.json");
        try (KeyValueStoragePort<Integer, String> port = fileAdapter(file)) {
            assertTrue(port.createIfAbsent(1, "first")
                .handle((__, throwable) -> throwable != null).get(5, TimeUnit.SECONDS));

            assertTrue(parent.delete());
            assertEquals("second", port.createIfAbsent(1, "second").get(5, TimeUnit.SECONDS));
            assertTrue(file.exists());
        }
    }

    private static void assertKeepsExistingValue(KeyValueStoragePort<Integer, String> port) throws Exception {
        assertEquals("first", port.createIfAbsent(1, "first").get(5, TimeUnit.SECONDS));
        assertEquals("first", port.createIfAbsent(1, "second").get(5, TimeUnit.SECONDS));
        assertEquals("first", port.read(1).get(5, TimeUnit.SECONDS));
    }

    private static KeyValueStoragePort<Integer, String> fileAdapter(File file) {
        return new JsonFileKeyValueStorageAdapter<>(
            file.toPath(), new Gson(), Object::toString, Integer::parseInt, String.class);
    }
}

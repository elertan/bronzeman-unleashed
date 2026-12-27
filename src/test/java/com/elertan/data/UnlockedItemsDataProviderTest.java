package com.elertan.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.elertan.models.ISOOffsetDateTime;
import com.elertan.models.UnlockedItem;
import com.elertan.remote.KeyValueStoragePort;
import com.elertan.remote.StorageService;
import com.elertan.remote.firebase.FirebaseRealtimeDatabase;
import com.elertan.remote.firebase.FirebaseRealtimeDatabaseURL;
import com.elertan.remote.firebase.storageAdapters.UnlockedItemsFirebaseKeyValueStorageAdapter;
import com.google.gson.Gson;
import com.google.inject.Guice;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class UnlockedItemsDataProviderTest {

    private static final int ITEM_ID = 28810;
    private static final long PLAYER_A = 1L;
    private static final long PLAYER_B = 2L;

    private final Gson gson = new Gson();
    private final FakeFirebase firebase = new FakeFirebase();
    private FirebaseRealtimeDatabase db;
    private UnlockedItemsDataProvider provider;

    @Before
    public void setUp() throws Exception {
        OkHttpClient httpClient = new OkHttpClient.Builder().addInterceptor(firebase).build();
        db = new FirebaseRealtimeDatabase(
            httpClient, gson, new FirebaseRealtimeDatabaseURL("https://test.firebaseio.com"));
        KeyValueStoragePort<Integer, UnlockedItem> port =
            new UnlockedItemsFirebaseKeyValueStorageAdapter(db, gson);
        StorageService storageService = new StorageService(null, null, null, null) {
            @Override
            public KeyValueStoragePort<Integer, UnlockedItem> getUnlockedItemsStoragePort() {
                return port;
            }
        };
        storageService.getState().set(StorageService.State.Ready);

        provider = Guice.createInjector(
            binder -> binder.bind(StorageService.class).toInstance(storageService)
        ).getInstance(UnlockedItemsDataProvider.class);
        provider.startUp();
        provider.await(null).get(5, TimeUnit.SECONDS);
    }

    @After
    public void tearDown() throws Exception {
        db.close();
        provider.shutDown();
    }

    @Test
    public void newUnlockIsStored() throws Exception {
        provider.addUnlockedItem(unlockBy(PLAYER_B)).get(5, TimeUnit.SECONDS);

        assertEquals(PLAYER_B, storedOwner());
        assertEquals(PLAYER_B, localOwner());
    }

    @Test
    public void unlockMissedByThisClientKeepsItsOwner() throws Exception {
        firebase.unlockedItems.put(ITEM_ID, gson.toJson(unlockBy(PLAYER_A)));
        assertFalse(provider.getUnlockedItemsMap().containsKey(ITEM_ID));

        UnlockedItem stored = provider.addUnlockedItem(unlockBy(PLAYER_B)).get(5, TimeUnit.SECONDS);

        assertEquals(PLAYER_A, stored.getAcquiredByAccountHash());
        assertEquals(PLAYER_A, storedOwner());
        assertEquals(PLAYER_A, localOwner());
    }

    @Test
    public void knownUnlockIsNotReplaced() throws Exception {
        provider.addUnlockedItem(unlockBy(PLAYER_A)).get(5, TimeUnit.SECONDS);
        firebase.failWrites = true;

        UnlockedItem stored = provider.addUnlockedItem(unlockBy(PLAYER_B)).get(5, TimeUnit.SECONDS);

        assertEquals(PLAYER_A, stored.getAcquiredByAccountHash());
        assertEquals(PLAYER_A, localOwner());
    }

    @Test
    public void failedUnlockCanBeTriedAgain() throws Exception {
        CompletableFuture<String> firstEvent = listenForFirstEvent();
        firebase.failWrites = true;
        assertTrue(provider.addUnlockedItem(unlockBy(PLAYER_B))
            .handle((__, throwable) -> throwable != null).get(5, TimeUnit.SECONDS));
        assertFalse(provider.getUnlockedItemsMap().containsKey(ITEM_ID));
        assertEquals("full update", firstEvent.get(5, TimeUnit.SECONDS));

        firebase.failWrites = false;
        provider.addUnlockedItem(unlockBy(PLAYER_B)).get(5, TimeUnit.SECONDS);
        assertEquals(PLAYER_B, storedOwner());
    }

    @Test
    public void connectingLoadsMissedUnlocks() throws Exception {
        firebase.unlockedItems.put(ITEM_ID, gson.toJson(unlockBy(PLAYER_A)));
        CompletableFuture<String> firstEvent = listenForFirstEvent();

        db.getStream().start();

        // A snapshot must not be announced as a new unlock
        assertEquals("full update", firstEvent.get(5, TimeUnit.SECONDS));
        assertEquals(PLAYER_A, localOwner());
    }

    @Test
    public void connectingClearsUnlocksWhenSnapshotLacksThem() throws Exception {
        assertConnectingClearsUnlocks("{\"Members\":{}}");
    }

    @Test
    public void connectingClearsUnlocksWhenDatabaseIsEmpty() throws Exception {
        assertConnectingClearsUnlocks("null");
    }

    private void assertConnectingClearsUnlocks(String snapshot) throws Exception {
        provider.addUnlockedItem(unlockBy(PLAYER_A)).get(5, TimeUnit.SECONDS);
        CompletableFuture<String> firstEvent = listenForFirstEvent();
        firebase.snapshot = snapshot;

        db.getStream().start();

        assertEquals("full update", firstEvent.get(5, TimeUnit.SECONDS));
        assertTrue(provider.getUnlockedItemsMap().isEmpty());
    }

    private CompletableFuture<String> listenForFirstEvent() {
        CompletableFuture<String> firstEvent = new CompletableFuture<>();
        provider.addUnlockedItemsMapListener(new UnlockedItemsDataProvider.UnlockedItemsMapListener() {
            @Override
            public void onUpdate(UnlockedItem unlockedItem) {
                firstEvent.complete("update");
            }

            @Override
            public void onDelete(UnlockedItem unlockedItem) {
                firstEvent.complete("delete");
            }

            @Override
            public void onFullUpdate() {
                firstEvent.complete("full update");
            }
        });
        return firstEvent;
    }

    private static UnlockedItem unlockBy(long accountHash) {
        return new UnlockedItem(ITEM_ID, "Zombie axe", accountHash,
            new ISOOffsetDateTime(OffsetDateTime.now()), null, false, null);
    }

    private long storedOwner() {
        return gson.fromJson(firebase.unlockedItems.get(ITEM_ID), UnlockedItem.class)
            .getAcquiredByAccountHash();
    }

    private long localOwner() {
        return provider.getUnlockedItemsMap().get(ITEM_ID).getAcquiredByAccountHash();
    }

    /** Answers like the Firebase REST API, for the unlocked items only. */
    private static final class FakeFirebase implements Interceptor {

        private final Map<Integer, String> unlockedItems = new ConcurrentHashMap<>();
        private volatile boolean failWrites;
        // Overrides the data that the stream sends on connect
        private volatile String snapshot;

        @Override
        public Response intercept(Chain chain) throws IOException {
            Request request = chain.request();
            if ("text/event-stream".equals(request.header("Accept"))) {
                String data = snapshot != null ? snapshot : "{\"UnlockedItems\":" + allItems() + "}";
                return respond(request, 200, "event: put\ndata: {\"path\":\"/\",\"data\":" + data + "}\n\n");
            }
            String target = request.method() + " " + request.url().encodedPath();
            if (target.equals("GET /UnlockedItems.json")) {
                return respond(request, 200, allItems());
            }
            if (!target.equals("PUT /UnlockedItems/" + ITEM_ID + ".json")) {
                return respond(request, 404, "{}");
            }
            if (failWrites) {
                return respond(request, 503, "{}");
            }
            String existing = unlockedItems.get(ITEM_ID);
            if ("null_etag".equals(request.header("if-match")) && existing != null) {
                return respond(request, 412, existing);
            }
            Buffer body = new Buffer();
            request.body().writeTo(body);
            String json = body.readUtf8();
            unlockedItems.put(ITEM_ID, json);
            return respond(request, 200, json);
        }

        private String allItems() {
            String item = unlockedItems.get(ITEM_ID);
            return item == null ? "null" : "{\"" + ITEM_ID + "\":" + item + "}";
        }

        private static Response respond(Request request, int code, String body) {
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("test")
                .body(ResponseBody.create(MediaType.parse("application/json"), body))
                .build();
        }
    }
}

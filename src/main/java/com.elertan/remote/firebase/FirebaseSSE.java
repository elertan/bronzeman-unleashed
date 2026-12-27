package com.elertan.remote.firebase;

import com.google.gson.JsonElement;
import lombok.EqualsAndHashCode;
import lombok.Getter;

@Getter
@EqualsAndHashCode
public final class FirebaseSSE {

    private final FirebaseSSEType type;
    private final String path;
    private final JsonElement data;

    public FirebaseSSE(FirebaseSSEType type, String path, JsonElement data) {
        this.type = type;
        this.path = path;
        this.data = data;
    }

    /**
     * The stream listens to the database root, so every (re)connect starts with a snapshot of all
     * data at "/". For that event, returns an event with only the data at the base path. Firebase
     * leaves out empty nodes, so the data is null when the snapshot does not have the node.
     * Returns any other event unchanged.
     */
    FirebaseSSE scopedTo(String basePath) {
        if (!"/".equals(path)) {
            return this;
        }
        JsonElement nodeData = data != null && data.isJsonObject()
            ? data.getAsJsonObject().get(basePath.substring(1))
            : null;
        return new FirebaseSSE(type, basePath, nodeData);
    }

    @Override
    public String toString() {
        return "FirebaseSseEvent{type='" + type.raw() + "', path='" + path + "', data=" + data
            + "}";
    }

}
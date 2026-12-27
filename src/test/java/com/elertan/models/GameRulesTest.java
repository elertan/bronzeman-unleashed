package com.elertan.models;

import static org.junit.Assert.assertEquals;

import com.google.gson.Gson;
import java.time.OffsetDateTime;
import org.junit.Test;

public class GameRulesTest {

    // Every reconnect sends the rules again. Unequal rules would be announced in chat as changed.
    @Test
    public void sameStoredRulesAreEqual() {
        Gson gson = new Gson();
        String json = gson.toJson(
            GameRules.createWithDefaults(1L, new ISOOffsetDateTime(OffsetDateTime.now())));

        assertEquals(gson.fromJson(json, GameRules.class), gson.fromJson(json, GameRules.class));
    }
}

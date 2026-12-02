package com.gravo.Meher.data.local;

import android.content.Context;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.google.firebase.auth.FirebaseAuth;

import java.lang.reflect.Type;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Stores each Firebase UID's cart separately on the device.
 */
public final class LocalCartManager {
    private static final String PREFS = "local_cart";
    private static final Gson GSON = new Gson();
    private static final Type ITEMS_TYPE = new TypeToken<Map<String, Integer>>() {}.getType();

    private LocalCartManager() {}

    public static synchronized Map<String, Integer> getItems(Context context) {
        String json = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(itemsKey(), null);
        if (json == null) return new HashMap<>();
        Map<String, Integer> items = GSON.fromJson(json, ITEMS_TYPE);
        return items == null ? new HashMap<>() : new HashMap<>(items);
    }

    public static synchronized void setQuantity(Context context, String productId, int quantity) {
        if (productId == null || productId.trim().isEmpty()) return;
        Map<String, Integer> items = getItems(context);
        if (quantity > 0) {
            items.put(productId, quantity);
        } else {
            items.remove(productId);
        }
        save(context, items);
    }

    public static synchronized int getQuantity(Context context, String productId) {
        Integer quantity = getItems(context).get(productId);
        return quantity == null ? 0 : Math.max(0, quantity);
    }

    public static synchronized int getTotalCount(Context context) {
        int total = 0;
        for (Integer quantity : getItems(context).values()) {
            if (quantity != null) total += Math.max(0, quantity);
        }
        return total;
    }

    public static synchronized void clearCart(Context context) {
        save(context, Collections.emptyMap());
    }

    private static void save(Context context, Map<String, Integer> items) {
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(itemsKey(), GSON.toJson(items))
                .apply();
    }

    private static String itemsKey() {
        String uid = FirebaseAuth.getInstance().getCurrentUser() == null
                ? "anonymous" : FirebaseAuth.getInstance().getCurrentUser().getUid();
        return "items_" + uid;
    }
}

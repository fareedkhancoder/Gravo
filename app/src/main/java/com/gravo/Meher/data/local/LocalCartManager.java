package com.gravo.Meher.data.local;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.google.firebase.auth.FirebaseAuth;

import java.lang.reflect.Type;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Stores each Firebase UID's cart separately on the device.
 */
public final class LocalCartManager {
    public interface CartChangeListener {
        void onCartChanged();
    }

    private static final String PREFS = "local_cart";
    private static final Gson GSON = new Gson();
    private static final Type ITEMS_TYPE = new TypeToken<Map<String, Integer>>() {}.getType();
    private static final List<CartChangeListener> LISTENERS = new CopyOnWriteArrayList<>();

    private LocalCartManager() {}

    public static void addCartChangeListener(CartChangeListener listener) {
        if (listener != null && !LISTENERS.contains(listener)) {
            LISTENERS.add(listener);
        }
    }

    public static void removeCartChangeListener(CartChangeListener listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }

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
        notifyListeners();
    }

    private static void notifyListeners() {
        for (CartChangeListener listener : LISTENERS) {
            try {
                listener.onCartChanged();
            } catch (Exception ignored) {}
        }
    }

    public static void updateCartButton(Context context, View cartContainer, TextView badgeTextView, TextView valueTextView) {
        updateCartButton(context, cartContainer, badgeTextView, valueTextView, null);
    }

    public static void updateCartButton(Context context, View cartContainer, TextView badgeTextView, TextView valueTextView, Runnable onUpdated) {
        if (context == null) return;

        int totalCount = getTotalCount(context);
        if (totalCount <= 0) {
            if (badgeTextView != null) {
                badgeTextView.setText("0 items");
            }
            if (valueTextView != null) {
                valueTextView.setText("₹0");
            }
            if (cartContainer != null) {
                cartContainer.setVisibility(View.GONE);
            }
            if (onUpdated != null) {
                onUpdated.run();
            }
            return;
        }

        com.gravo.Meher.data.repository.ProductRepository repo = com.gravo.Meher.MyApplication.getProductRepository();
        if (repo == null) {
            String countText = totalCount == 1 ? "1 item" : totalCount + " items";
            if (badgeTextView != null) {
                badgeTextView.setText(countText);
            }
            if (cartContainer != null) {
                cartContainer.setVisibility(View.VISIBLE);
            }
            if (onUpdated != null) {
                onUpdated.run();
            }
            return;
        }

        repo.getCartItems(null, new com.gravo.Meher.data.repository.ProductRepository.CartItemsCallback() {
            @Override
            public void onSuccess(List<com.gravo.Meher.models.CartItem> cartItems) {
                int latestCount = getTotalCount(context);
                if (latestCount <= 0) {
                    if (badgeTextView != null) {
                        badgeTextView.setText("0 items");
                    }
                    if (valueTextView != null) {
                        valueTextView.setText("₹0");
                    }
                    if (cartContainer != null) {
                        cartContainer.setVisibility(View.GONE);
                    }
                    if (onUpdated != null) {
                        onUpdated.run();
                    }
                    return;
                }

                double totalValue = 0.0;
                if (cartItems != null) {
                    for (com.gravo.Meher.models.CartItem item : cartItems) {
                        if (item.getProduct() != null) {
                            totalValue += item.getProduct().getPrice() * item.getQuantity();
                        }
                    }
                }
                long roundedValue = Math.round(totalValue);
                String countText = latestCount == 1 ? "1 item" : latestCount + " items";
                if (badgeTextView != null) {
                    badgeTextView.setText(countText);
                }
                if (valueTextView != null) {
                    valueTextView.setText("₹" + roundedValue);
                }
                if (cartContainer != null) {
                    cartContainer.setVisibility(View.VISIBLE);
                }
                if (onUpdated != null) {
                    onUpdated.run();
                }
            }

            @Override
            public void onFreeDeliveryEligibilityChanged(boolean eligible) {}
        });
    }

    private static String itemsKey() {
        String uid = FirebaseAuth.getInstance().getCurrentUser() == null
                ? "anonymous" : FirebaseAuth.getInstance().getCurrentUser().getUid();
        return "items_" + uid;
    }
}

package com.gravo.Meher.ui.adapters;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.gravo.Meher.R;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.gravo.Meher.models.Order;

public class OrderAdapter extends RecyclerView.Adapter<OrderAdapter.OrderViewHolder> {
    public interface OnOrderClickListener {
        void onOrderClick(Order order);
        void onRateProducts(Order order);
    }

    private final Context context;
    private final List<Order> orders = new ArrayList<>();
    private final OnOrderClickListener listener;

    public OrderAdapter(Context context, OnOrderClickListener listener) {
        this.context = context;
        this.listener = listener;
    }

    public void submitList(List<Order> value) {
        orders.clear();
        if (value != null) orders.addAll(value);
        Collections.sort(orders, (a, b) -> {
            long left = dateMillis(a);
            long right = dateMillis(b);
            return Long.compare(right, left);
        });
        notifyDataSetChanged();
    }

    private static long dateMillis(Order order) {
        if (order.getOrderDate() != null) return order.getOrderDate().toDate().getTime();
        if (order.getCreatedAt() != null) return order.getCreatedAt().toDate().getTime();
        return 0L;
    }

    @NonNull
    @Override
    public OrderViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new OrderViewHolder(LayoutInflater.from(context)
                .inflate(R.layout.item_order_redesigned, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull OrderViewHolder holder, int position) {
        holder.bind(orders.get(position));
    }

    @Override
    public int getItemCount() {
        return orders.size();
    }

    final class OrderViewHolder extends RecyclerView.ViewHolder {
        private final TextView id;
        private final TextView date;
        private final TextView status;
        private final TextView statusMessage;
        private final TextView itemSummary;
        private final TextView total;
        private final TextView payment;
        private final TextView delivery;
        private final TextView reviewSummary;
        private final TextView action;
        private final ImageView imageOne;
        private final ImageView imageTwo;
        private final ImageView imageThree;
        private final View reviewPanel;

        OrderViewHolder(@NonNull View view) {
            super(view);
            id = view.findViewById(R.id.tvOrderCardId);
            date = view.findViewById(R.id.tvOrderCardDate);
            status = view.findViewById(R.id.tvOrderCardStatus);
            statusMessage = view.findViewById(R.id.tvOrderCardStatusMessage);
            itemSummary = view.findViewById(R.id.tvOrderCardItems);
            total = view.findViewById(R.id.tvOrderCardTotal);
            payment = view.findViewById(R.id.tvOrderCardPayment);
            delivery = view.findViewById(R.id.tvOrderCardDelivery);
            reviewSummary = view.findViewById(R.id.tvOrderCardReviewSummary);
            action = view.findViewById(R.id.btnOrderCardAction);
            imageOne = view.findViewById(R.id.ivOrderOne);
            imageTwo = view.findViewById(R.id.ivOrderTwo);
            imageThree = view.findViewById(R.id.ivOrderThree);
            reviewPanel = view.findViewById(R.id.orderReviewPanel);
        }

        void bind(Order order) {
            String rawStatus = safe(order.getOrderStatus(), "PENDING_CHECKOUT").toUpperCase(Locale.US);
            String displayStatus = rawStatus.replace('_', ' ');
            id.setText("Order #" + shortId(order.getOrderId()));
            date.setText(formatDate(order));
            status.setText(displayStatus);
            total.setText(String.format(Locale.US, "₹%.2f", order.getTotalAmount()));
            payment.setText("Payment  •  " + safe(order.getPaymentMethod(), "Not available")
                    + "  " + safe(order.getPaymentStatus(), "PENDING"));
            String deliveryInfo = !android.text.TextUtils.isEmpty(order.getSlot()) ? order.getSlot() : safe(order.getDeliveryType(), "Standard");
            delivery.setText("Delivery  •  " + deliveryInfo);
            int count = order.getItems() == null ? 0 : order.getItems().size();
            itemSummary.setText(count + (count == 1 ? " product" : " products"));

            boolean delivered = "DELIVERED".equals(rawStatus);
            int reviewed = reviewedCount(order);
            int eligible = count;
            reviewPanel.setVisibility(delivered ? View.VISIBLE : View.GONE);
            if (delivered) {
                if (reviewed < eligible) {
                    statusMessage.setText("Delivered successfully");
                    reviewSummary.setText(reviewed == 0 ? "Your products are ready for a review"
                            : (eligible - reviewed) + " product" + (eligible - reviewed == 1 ? "" : "s") + " awaiting review");
                    action.setText(reviewed == 0 ? "Rate products" : "Continue reviewing");
                } else {
                    statusMessage.setText("Delivered and reviewed");
                    reviewSummary.setText("All purchased products reviewed");
                    action.setText("Rate products");
                }
                action.setVisibility(View.VISIBLE);
                action.setOnClickListener(v -> listener.onRateProducts(order));
            } else {
                statusMessage.setText(statusMessageFor(rawStatus));
                action.setVisibility(View.GONE);
            }
            itemView.setOnClickListener(v -> listener.onOrderClick(order));
            bindImages(order.getItems());
        }

        private void bindImages(List<Map<String, Object>> items) {
            ImageView[] views = {imageOne, imageTwo, imageThree};
            for (int i = 0; i < views.length; i++) {
                views[i].setVisibility(View.GONE);
                if (items != null && i < items.size()) {
                    Object image = first(items.get(i), "imageUrl", "image", "thumbnailUrl");
                    if (image != null && !TextUtils.isEmpty(String.valueOf(image))) {
                        views[i].setVisibility(View.VISIBLE);
                        Glide.with(views[i]).load(image).placeholder(R.drawable.placeholder_image).centerCrop().into(views[i]);
                    }
                }
            }
        }
    }

    private static String safe(String value, String fallback) {
        return TextUtils.isEmpty(value) ? fallback : value;
    }

    private static String shortId(String value) {
        if (TextUtils.isEmpty(value)) return "—";
        return value.length() > 10 ? value.substring(0, 10).toUpperCase(Locale.US) : value;
    }

    private static String formatDate(Order order) {
        long millis = dateMillis(order);
        return millis == 0 ? "Date unavailable" : new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
                .format(millis);
    }

    private static String statusMessageFor(String status) {
        switch (status) {
            case "AWAITING_PAYMENT": return "Payment is still pending";
            case "CONFIRMED": return "Order confirmed — we’ll prepare it soon";
            case "PROCESSING": return "Your order is being prepared";
            case "SHIPPED": return "Your order is on its way";
            case "OUT_FOR_DELIVERY": return "Your order is out for delivery";
            case "CANCELLED": return "This order was cancelled";
            default: return "We’re updating your order";
        }
    }

    private static int reviewedCount(Order order) {
        if (order.getReviewSummary() != null) {
            int count = 0;
            for (Boolean reviewed : order.getReviewSummary().values()) {
                if (Boolean.TRUE.equals(reviewed)) count++;
            }
            return count;
        }
        int reviewed = 0;
        if (order.getItems() == null) return 0;
        for (Map<String, Object> item : order.getItems()) {
            Object value = item.get("reviewed");
            if (Boolean.TRUE.equals(value) || "true".equalsIgnoreCase(String.valueOf(value))) reviewed++;
        }
        return reviewed;
    }

    private static Object first(Map<String, Object> item, String... keys) {
        if (item == null) return null;
        for (String key : keys) if (item.get(key) != null) return item.get(key);
        return null;
    }
}

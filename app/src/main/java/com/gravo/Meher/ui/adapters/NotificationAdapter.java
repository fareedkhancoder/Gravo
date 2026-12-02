package com.gravo.Meher.ui.adapters;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import com.gravo.Meher.models.NotificationItem;
import com.gravo.Meher.models.Order;
import com.gravo.Meher.R;

public class NotificationAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private static final int TYPE_ORDER = 0;
    private static final int TYPE_OTP = 1;

    private final List<NotificationItem> items;

    public NotificationAdapter(List<NotificationItem> items) {
        this.items = items;
    }

    @Override
    public int getItemViewType(int position) {
        return items.get(position).isOtp() ? TYPE_OTP : TYPE_ORDER;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout = viewType == TYPE_OTP
                ? R.layout.item_notification_otp
                : R.layout.item_notification;
        View view = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
        return viewType == TYPE_OTP
                ? new OtpViewHolder(view)
                : new OrderViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        NotificationItem item = items.get(position);
        String time = formatTime(item.getTimestamp());
        if (holder instanceof OtpViewHolder) {
            OtpViewHolder otpHolder = (OtpViewHolder) holder;
            otpHolder.time.setText(time);
            otpHolder.otp.setText(item.getOtp());
            otpHolder.message.setText(item.getOrderId() == null || item.getOrderId().isEmpty()
                    ? "Share this OTP with the delivery partner when you receive your order."
                    : "Share this OTP with the delivery partner for order #" + item.getOrderId() + ".");
        } else {
            OrderViewHolder orderHolder = (OrderViewHolder) holder;
            orderHolder.time.setText(time);
            String orderId = item.getOrderId();
            orderHolder.title.setText("Order update");
            orderHolder.message.setText(orderId == null || orderId.isEmpty()
                    ? item.getStatus()
                    : "Order #" + orderId + ": " + item.getStatus());
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static String formatTime(com.google.firebase.Timestamp timestamp) {
        if (timestamp == null) return "";
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(timestamp.toDate().getTime()));
    }

    private static class OrderViewHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView time;
        final TextView message;

        OrderViewHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.tvTitle);
            time = itemView.findViewById(R.id.tvTime);
            message = itemView.findViewById(R.id.tvMessage);
        }
    }

    private static class OtpViewHolder extends RecyclerView.ViewHolder {
        final TextView time;
        final TextView message;
        final TextView otp;

        OtpViewHolder(@NonNull View itemView) {
            super(itemView);
            time = itemView.findViewById(R.id.tvTime);
            message = itemView.findViewById(R.id.tvMessage);
            otp = itemView.findViewById(R.id.tvOtp);
        }
    }
}

package com.gravo.Meher.ui.adapters;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import android.graphics.drawable.Drawable;
import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.gravo.Meher.models.CartItem;
import com.gravo.Meher.models.Product;
import com.gravo.Meher.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;


public class OrderDetailAdapter extends RecyclerView.Adapter<OrderDetailAdapter.ViewHolder> {

    private final Context context;
    private final List<CartItem> items = new ArrayList<>();

    private final RequestOptions imageOptions = new RequestOptions()
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .placeholder(R.drawable.placeholder)
            .error(R.drawable.placeholder)
            .centerCrop();

    public OrderDetailAdapter(Context context, List<CartItem> itemList) {
        this.context = context;
        if (itemList != null) {
            this.items.addAll(itemList);
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_order_detail_product, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        CartItem item = items.get(position);
        if (item == null) return;

        Product product = item.getProduct();
        int quantity = item.getQuantity();

        // Title
        if (holder.tvProductName != null) {
            String name = product != null && product.getName() != null ? product.getName() : "Product";
            holder.tvProductName.setText(name);
        }

        // Quantity (Read only badge)
        if (holder.tvProductQuantity != null) {
            holder.tvProductQuantity.setText(String.format(Locale.getDefault(), "Qty: %d", Math.max(1, quantity)));
        }

        // Line Total Price
        if (holder.tvProductTotalPrice != null && product != null) {
            double price = product.getPrice();
            double lineTotal = price * Math.max(1, quantity);
            holder.tvProductTotalPrice.setText(String.format(Locale.US, "₹%.2f", lineTotal));
        }

        // Product Image
        if (holder.ivProductImage != null) {
            Glide.with(holder.ivProductImage).clear(holder.ivProductImage);
            if (product != null) {
                String primaryUrl = product.getTUrl();
                List<String> imageUrls = product.getImageUrls();
                String fallbackUrl = (imageUrls != null && !imageUrls.isEmpty()) ? imageUrls.get(0) : null;

                if (primaryUrl != null && !primaryUrl.trim().isEmpty()) {
                    String cleanPrimary = primaryUrl.trim();
                    RequestBuilder<Drawable> mainRequest = Glide.with(holder.ivProductImage)
                            .asDrawable()
                            .load(cleanPrimary)
                            .apply(imageOptions);

                    if (fallbackUrl != null && !fallbackUrl.trim().isEmpty() && !fallbackUrl.trim().equals(cleanPrimary)) {
                        RequestBuilder<Drawable> fallbackRequest = Glide.with(holder.ivProductImage)
                                .asDrawable()
                                .load(fallbackUrl.trim())
                                .apply(imageOptions);
                        mainRequest = mainRequest.error(fallbackRequest);
                    }

                    mainRequest.into(holder.ivProductImage);
                } else if (fallbackUrl != null && !fallbackUrl.trim().isEmpty()) {
                    Glide.with(holder.ivProductImage)
                            .load(fallbackUrl.trim())
                            .apply(imageOptions)
                            .into(holder.ivProductImage);
                } else {
                    holder.ivProductImage.setImageResource(R.drawable.placeholder);
                }
            } else {
                holder.ivProductImage.setImageResource(R.drawable.placeholder);
            }
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public void setItems(List<CartItem> newItems) {
        this.items.clear();
        if (newItems != null) {
            this.items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        ImageView ivProductImage;
        TextView tvProductName;
        TextView tvProductQuantity;
        TextView tvProductTotalPrice;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            ivProductImage = itemView.findViewById(R.id.ivProductImage);
            tvProductName = itemView.findViewById(R.id.tvProductName);
            tvProductQuantity = itemView.findViewById(R.id.tvProductQuantity);
            tvProductTotalPrice = itemView.findViewById(R.id.tvProductTotalPrice);
        }
    }
}

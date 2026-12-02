package com.gravo.Meher.ui.adapters;

import android.content.Context;
import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.google.android.material.button.MaterialButton;
import com.gravo.Meher.ui.activities.ProductDetailActivity;
import com.gravo.Meher.data.local.CachedWishlistItemEntity;

import java.util.Locale;
import com.gravo.Meher.models.Product;
import com.gravo.Meher.R;

public class WishlistAdapter extends ListAdapter<CachedWishlistItemEntity, WishlistAdapter.WishlistViewHolder> {

    public interface OnWishlistActionListener {
        void onAddToCart(CachedWishlistItemEntity item);
        void onRemoveFromWishlist(CachedWishlistItemEntity item);
    }

    private final Context context;
    private final OnWishlistActionListener listener;

    public WishlistAdapter(Context context, OnWishlistActionListener listener) {
        super(DIFF_CALLBACK);
        this.context = context;
        this.listener = listener;
    }

    private static final DiffUtil.ItemCallback<CachedWishlistItemEntity> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<CachedWishlistItemEntity>() {
                @Override
                public boolean areItemsTheSame(@NonNull CachedWishlistItemEntity oldItem, @NonNull CachedWishlistItemEntity newItem) {
                    return oldItem.userId.equals(newItem.userId) && oldItem.productId.equals(newItem.productId);
                }

                @Override
                public boolean areContentsTheSame(@NonNull CachedWishlistItemEntity oldItem, @NonNull CachedWishlistItemEntity newItem) {
                    return oldItem.currentSellingPrice == newItem.currentSellingPrice &&
                            oldItem.productAvailability == newItem.productAvailability &&
                            equalsNullable(oldItem.productName, newItem.productName) &&
                            equalsNullable(oldItem.productImageUrl, newItem.productImageUrl);
                }

                private boolean equalsNullable(String a, String b) {
                    return (a == null && b == null) || (a != null && a.equals(b));
                }
            };

    @NonNull
    @Override
    public WishlistViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_wishlist_card, parent, false);
        return new WishlistViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull WishlistViewHolder holder, int position) {
        CachedWishlistItemEntity item = getItem(position);
        if (item == null) return;

        holder.productName.setText(item.productName != null ? item.productName : "Product");
        holder.productPrice.setText(String.format(Locale.US, "₹%.2f", item.currentSellingPrice));

        String rawUrl = item.productImageUrl;
        String imageUrl = (rawUrl != null && !rawUrl.trim().isEmpty() && !rawUrl.equalsIgnoreCase("null")) ? rawUrl : null;

        if (imageUrl != null) {
            Glide.with(context)
                    .load(imageUrl)
                    .placeholder(R.drawable.placeholder)
                    .error(R.drawable.placeholder)
                    .into(holder.productImage);
        } else {
            holder.productImage.setImageResource(R.drawable.placeholder);
        }

        holder.btnRemove.setOnClickListener(v -> {
            if (listener != null) listener.onRemoveFromWishlist(item);
        });

        holder.btnAddToCart.setOnClickListener(v -> {
            if (listener != null) listener.onAddToCart(item);
        });

        holder.itemView.setOnClickListener(v -> {
            Intent intent = new Intent(context, ProductDetailActivity.class);
            intent.putExtra("PRODUCT_ID", item.productId);
            context.startActivity(intent);
        });
    }

    public static class WishlistViewHolder extends RecyclerView.ViewHolder {
        ImageView productImage;
        ImageView btnRemove;
        TextView productName;
        TextView productPrice;
        MaterialButton btnAddToCart;

        public WishlistViewHolder(@NonNull View itemView) {
            super(itemView);
            productImage = itemView.findViewById(R.id.wishlistProductImage);
            btnRemove = itemView.findViewById(R.id.btnRemoveWishlist);
            productName = itemView.findViewById(R.id.wishlistProductName);
            productPrice = itemView.findViewById(R.id.wishlistProductPrice);
            btnAddToCart = itemView.findViewById(R.id.btnWishlistAddToCart);
        }
    }
}

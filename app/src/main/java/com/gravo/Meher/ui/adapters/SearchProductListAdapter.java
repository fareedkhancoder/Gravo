package com.gravo.Meher.ui.adapters;

import android.content.Context;
import android.graphics.Paint;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import android.graphics.drawable.Drawable;
import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.button.MaterialButton;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.SetOptions;
import com.gravo.Meher.data.local.LocalCartManager;
import com.gravo.Meher.models.Product;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.gravo.Meher.R;

public class SearchProductListAdapter extends RecyclerView.Adapter<SearchProductListAdapter.SearchProductViewHolder> {

    public interface OnSearchProductActionListener {
        void onProductClick(Product product);
        void onCartUpdated();
    }

    private final Context context;
    private final List<Product> productList;
    private final OnSearchProductActionListener listener;
    private final Set<String> wishlistProductIds = new HashSet<>();
    private final FirebaseFirestore firestore = FirebaseFirestore.getInstance();

    private final RequestOptions imageOptions = new RequestOptions()
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .placeholder(R.drawable.ic_placeholder)
            .error(R.drawable.ic_placeholder)
            .dontAnimate()
            .override(400, 400);

    public SearchProductListAdapter(@NonNull Context context, List<Product> productList, OnSearchProductActionListener listener) {
        this.context = context;
        this.productList = productList != null ? productList : new ArrayList<>();
        this.listener = listener;
        loadWishlist();
    }

    private void loadWishlist() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) return;
        firestore.collection("users").document(user.getUid())
                .get()
                .addOnSuccessListener(snapshot -> {
                    if (snapshot.exists()) {
                        Object raw = snapshot.get("wishlist");
                        if (raw instanceof List) {
                            wishlistProductIds.clear();
                            for (Object item : (List<?>) raw) {
                                if (item != null) wishlistProductIds.add(String.valueOf(item));
                            }
                            notifyDataSetChanged();
                        }
                    }
                });
    }

    @NonNull
    @Override
    public SearchProductViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_product_search_list, parent, false);
        return new SearchProductViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull SearchProductViewHolder holder, int position) {
        Product product = productList.get(position);
        if (product == null) return;

        // Name
        holder.productName.setText(product.getName() != null ? product.getName() : "");

        // Variant / Specification
        String variant = product.getVariantTitle();
        if ((variant == null || variant.trim().isEmpty()) && product.getSpecifications() != null) {
            variant = product.getSpecifications().get("Net Quantity");
            if (variant == null) variant = product.getSpecifications().get("Weight");
        }
        if (variant != null && !variant.trim().isEmpty()) {
            holder.productVariant.setVisibility(View.VISIBLE);
            holder.productVariant.setText(variant);
        } else {
            holder.productVariant.setVisibility(View.GONE);
        }

        // Badge Tag (Bestseller vs Offer)
        double discountPercent = calculateDiscount(product);
        Double avgRating = getAverageRating(product);
        if (avgRating != null && avgRating >= 4.5) {
            holder.tvBadgeTag.setVisibility(View.VISIBLE);
            holder.tvBadgeTag.setText("Bestseller");
            holder.tvBadgeTag.setBackgroundResource(R.drawable.bg_badge_bestseller);
        } else if (discountPercent > 20) {
            holder.tvBadgeTag.setVisibility(View.VISIBLE);
            holder.tvBadgeTag.setText("Offer");
            holder.tvBadgeTag.setBackgroundResource(R.drawable.bg_badge_offer);
        } else {
            holder.tvBadgeTag.setVisibility(View.GONE);
        }

        // Wishlist Button State
        boolean isSavedInWishlist = wishlistProductIds.contains(product.getProductId());
        holder.btnWishlist.setImageResource(isSavedInWishlist ? R.drawable.ic_heart_filled : R.drawable.ic_heart);
        holder.btnWishlist.setOnClickListener(v -> toggleWishlist(product, holder));

        // Prices & Discount
        double sellingPrice = sanitizePrice(product.getPrice());
        holder.productPrice.setText("₹" + Math.round(sellingPrice));

        Double mrpValue = product.getMRP();
        double mrp = 0;
        if (mrpValue != null && mrpValue > sellingPrice) {
            mrp = mrpValue;
        } else if (discountPercent > 0 && discountPercent < 100) {
            mrp = sellingPrice / (1.0 - (discountPercent / 100.0));
        }

        if (discountPercent > 0 && mrp > sellingPrice) {
            holder.productMRP.setVisibility(View.VISIBLE);
            holder.productMRP.setText("₹" + Math.round(mrp));
            holder.productMRP.setPaintFlags(holder.productMRP.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);

            holder.productDiscount.setVisibility(View.VISIBLE);
            holder.productDiscount.setText(String.format(Locale.getDefault(), "%.0f%% OFF", discountPercent));
        } else {
            holder.productMRP.setVisibility(View.GONE);
            holder.productDiscount.setVisibility(View.GONE);
        }

        // Rating
        if (avgRating != null && avgRating > 0) {
            holder.ratingContainer.setVisibility(View.VISIBLE);
            holder.productRating.setText(String.format(Locale.US, "%.1f", avgRating));

            int count = product.getRatingCount() != null ? product.getRatingCount() : 0;
            if (count > 0) {
                holder.productRatingCount.setVisibility(View.VISIBLE);
                holder.productRatingCount.setText(String.format(Locale.US, "(%,d)", count));
            } else {
                holder.productRatingCount.setVisibility(View.GONE);
            }
        } else {
            holder.ratingContainer.setVisibility(View.GONE);
        }

        // Image
        Glide.with(holder.productImageView).clear(holder.productImageView);
        String primaryUrl = product.getSUrl();
        List<String> imageUrls = product.getImageUrls();
        String fallbackUrl = (imageUrls != null && !imageUrls.isEmpty()) ? imageUrls.get(0) : product.getTUrl();

        if (primaryUrl != null && !primaryUrl.trim().isEmpty()) {
            primaryUrl = primaryUrl.trim();
            RequestBuilder<Drawable> mainRequest = Glide.with(holder.productImageView)
                    .asDrawable()
                    .load(primaryUrl)
                    .apply(imageOptions);

            if (fallbackUrl != null && !fallbackUrl.trim().isEmpty() && !fallbackUrl.trim().equals(primaryUrl)) {
                RequestBuilder<Drawable> fallbackRequest = Glide.with(holder.productImageView)
                        .asDrawable()
                        .load(fallbackUrl.trim())
                        .apply(imageOptions);
                mainRequest = mainRequest.error(fallbackRequest);
            }

            mainRequest.into(holder.productImageView);
        } else if (fallbackUrl != null && !fallbackUrl.trim().isEmpty()) {
            Glide.with(holder.productImageView)
                    .load(fallbackUrl.trim())
                    .apply(imageOptions)
                    .into(holder.productImageView);
        } else {
            holder.productImageView.setImageResource(R.drawable.ic_placeholder);
        }

        // Cart Stepper Logic
        int currentQty = LocalCartManager.getQuantity(context, product.getProductId());
        updateCartStepperUI(holder, currentQty);

        holder.btnAddToCart.setOnClickListener(v -> {
            LocalCartManager.setQuantity(context, product.getProductId(), 1);
            updateCartStepperUI(holder, 1);
            if (listener != null) listener.onCartUpdated();
        });

        holder.btnPlus.setOnClickListener(v -> {
            int qty = LocalCartManager.getQuantity(context, product.getProductId()) + 1;
            int maxLimit = product.getMaxAllowedQuantity();
            if (maxLimit > 0 && qty > maxLimit) {
                Toast.makeText(context, "Maximum buying limit reached", Toast.LENGTH_SHORT).show();
                return;
            }
            LocalCartManager.setQuantity(context, product.getProductId(), qty);
            updateCartStepperUI(holder, qty);
            if (listener != null) listener.onCartUpdated();
        });

        holder.btnMinus.setOnClickListener(v -> {
            int qty = LocalCartManager.getQuantity(context, product.getProductId()) - 1;
            LocalCartManager.setQuantity(context, product.getProductId(), Math.max(0, qty));
            updateCartStepperUI(holder, Math.max(0, qty));
            if (listener != null) listener.onCartUpdated();
        });

        // Click Item -> Open Detail
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onProductClick(product);
        });
    }

    private void updateCartStepperUI(SearchProductViewHolder holder, int quantity) {
        if (quantity > 0) {
            holder.btnAddToCart.setVisibility(View.GONE);
            holder.stepperContainer.setVisibility(View.VISIBLE);
            holder.tvQuantity.setText(String.valueOf(quantity));
        } else {
            holder.btnAddToCart.setVisibility(View.VISIBLE);
            holder.stepperContainer.setVisibility(View.GONE);
        }
    }

    private void toggleWishlist(Product product, SearchProductViewHolder holder) {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) {
            Toast.makeText(context, "Please sign in to save items", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean currentlySaved = wishlistProductIds.contains(product.getProductId());
        if (currentlySaved) {
            wishlistProductIds.remove(product.getProductId());
        } else {
            wishlistProductIds.add(product.getProductId());
        }
        holder.btnWishlist.setImageResource(!currentlySaved ? R.drawable.ic_heart_filled : R.drawable.ic_heart);

        firestore.collection("users").document(user.getUid())
                .set(Collections.singletonMap("wishlist", new ArrayList<>(wishlistProductIds)), SetOptions.merge())
                .addOnSuccessListener(aVoid -> {
                    Toast.makeText(context, !currentlySaved ? "Saved to wishlist" : "Removed from wishlist", Toast.LENGTH_SHORT).show();
                })
                .addOnFailureListener(error -> {
                    if (currentlySaved) wishlistProductIds.add(product.getProductId());
                    else wishlistProductIds.remove(product.getProductId());
                    holder.btnWishlist.setImageResource(currentlySaved ? R.drawable.ic_heart_filled : R.drawable.ic_heart);
                });
    }

    private double calculateDiscount(Product product) {
        Double mrp = product.getMRP();
        double price = product.getPrice();
        if (mrp != null && mrp > 0) {
            return ((mrp - price) / mrp) * 100.0;
        }
        if (product.getDiscountPercent() > 0) return product.getDiscountPercent();
        return 0.0;
    }

    private Double getAverageRating(Product product) {
        return product.getAverageRating();
    }

    private double sanitizePrice(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value) || value < 0) return 0.0;
        return value;
    }

    @Override
    public int getItemCount() {
        return productList.size();
    }

    public void updateList(List<Product> newList) {
        productList.clear();
        if (newList != null) productList.addAll(newList);
        notifyDataSetChanged();
    }

    public static class SearchProductViewHolder extends RecyclerView.ViewHolder {
        final ImageView productImageView;
        final TextView tvBadgeTag;
        final ImageView btnWishlist;
        final TextView productName;
        final TextView productVariant;
        final View ratingContainer;
        final TextView productRating;
        final TextView productRatingCount;
        final TextView productPrice;
        final TextView productMRP;
        final TextView productDiscount;
        final MaterialButton btnAddToCart;
        final View stepperContainer;
        final ImageView btnMinus;
        final TextView tvQuantity;
        final ImageView btnPlus;

        public SearchProductViewHolder(@NonNull View itemView) {
            super(itemView);
            productImageView = itemView.findViewById(R.id.productImageView);
            tvBadgeTag = itemView.findViewById(R.id.tvBadgeTag);
            btnWishlist = itemView.findViewById(R.id.btnWishlist);
            productName = itemView.findViewById(R.id.productName);
            productVariant = itemView.findViewById(R.id.productVariant);
            ratingContainer = itemView.findViewById(R.id.ratingContainer);
            productRating = itemView.findViewById(R.id.productRating);
            productRatingCount = itemView.findViewById(R.id.productRatingCount);
            productPrice = itemView.findViewById(R.id.productPrice);
            productMRP = itemView.findViewById(R.id.productMRP);
            productDiscount = itemView.findViewById(R.id.productDiscount);
            btnAddToCart = itemView.findViewById(R.id.btnAddToCart);
            stepperContainer = itemView.findViewById(R.id.stepperContainer);
            btnMinus = itemView.findViewById(R.id.btnMinus);
            tvQuantity = itemView.findViewById(R.id.tvQuantity);
            btnPlus = itemView.findViewById(R.id.btnPlus);
        }
    }
}

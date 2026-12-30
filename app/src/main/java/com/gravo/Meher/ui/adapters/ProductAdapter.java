package com.gravo.Meher.ui.adapters;

import android.content.Context;
import android.graphics.Paint;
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
import com.gravo.Meher.models.Product;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.gravo.Meher.R;

public class ProductAdapter extends RecyclerView.Adapter<ProductAdapter.ProductViewHolder> {

    public interface OnProductClickListener {
        void onProductClick(Product product);
    }

    private final Context context;
    private final List<Product> productList;
    private final int layoutId;
    private final OnProductClickListener clickListener;

    private final DecimalFormat priceFormatter = new DecimalFormat("0.00");
    private final RequestOptions imageOptions = new RequestOptions()
            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
            .placeholder(R.drawable.placeholder)
            .error(R.drawable.placeholder)
            .dontAnimate()
            .override(400, 400);

    public ProductAdapter(@NonNull Context context, List<Product> productList, int layoutId, OnProductClickListener clickListener) {
        this.context = context;
        this.productList = productList != null ? productList : new ArrayList<>();
        this.layoutId = layoutId;
        this.clickListener = clickListener;
    }

    @NonNull
    @Override
    public ProductViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(layoutId, parent, false);
        return new ProductViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ProductViewHolder holder, int position) {
        Product product = productList.get(position);
        if (product == null) return;

        // 1. BRAND (Crash fix: Null check added because item_product.xml lacks this view)
        if (holder.productBrand != null) {
            String brand = product.getBrand();
            holder.productBrand.setText(brand != null ? brand : "");
        }

        // 2. PRODUCT NAME
        if (holder.productName != null) {
            String name = product.getName();
            holder.productName.setText(name != null ? name : "");
        }
        // 3. PRICES & DISCOUNT
        if (holder.productPrice != null && holder.productMRP != null && holder.productDiscount != null) {
            double finalSellingPrice = sanitizePrice(product.getPrice());
            holder.productPrice.setText(formatPrice(finalSellingPrice));

            Double mrpValue = product.getMRP();
            double mrp = 0;
            double discountPercent = 0;

            if (mrpValue != null && mrpValue > finalSellingPrice && mrpValue > 0) {
                mrp = mrpValue;
                discountPercent = ((mrpValue - finalSellingPrice) / mrpValue) * 100.0;
            } else if (product.getDiscountPercent() > 0 && product.getDiscountPercent() < 100) {
                discountPercent = product.getDiscountPercent();
                mrp = finalSellingPrice / (1.0 - (discountPercent / 100.0));
            }

            if (discountPercent > 0 && mrp > finalSellingPrice) {
                holder.productMRP.setVisibility(View.VISIBLE);
                holder.productDiscount.setVisibility(View.VISIBLE);

                holder.productMRP.setText(formatPrice(mrp));
                holder.productMRP.setPaintFlags(holder.productMRP.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);

                holder.productDiscount.setText(String.format(Locale.getDefault(), "%.0f%% off", discountPercent));
            } else {
                holder.productMRP.setVisibility(View.GONE);
                holder.productDiscount.setVisibility(View.GONE);
                holder.productMRP.setText("");
                holder.productDiscount.setText("");
            }
        }

        // 4. RATING
        if (holder.productRating != null) {
            Double avgRating = product.getAverageRating();
            if (avgRating != null && avgRating > 0) {
                holder.productRating.setVisibility(View.VISIBLE);
                holder.productRating.setText(String.format(Locale.US, "★ %.1f", avgRating));
            } else {
                holder.productRating.setVisibility(View.GONE);
            }
        }

        // 5. IMAGE
        if (holder.productImageView != null) {
            loadImage(holder.productImageView, product);
        }

        // 6. CLICK LISTENER
        holder.itemView.setOnClickListener(v -> {
            if (clickListener != null) {
                clickListener.onProductClick(product);
            }
        });
    }

    private void loadImage(@NonNull ImageView imageView, @NonNull Product product) {
        Glide.with(imageView).clear(imageView);

        String primaryUrl = product.getTUrl();
        List<String> imageUrls = product.getImageUrls();
        String fallbackUrl = (imageUrls != null && !imageUrls.isEmpty()) ? imageUrls.get(0) : null;

        if (primaryUrl != null && !primaryUrl.trim().isEmpty()) {
            primaryUrl = primaryUrl.trim();
            RequestBuilder<Drawable> mainRequest = Glide.with(imageView)
                    .asDrawable()
                    .load(primaryUrl)
                    .apply(imageOptions)
                    .thumbnail(0.25f);

            if (fallbackUrl != null && !fallbackUrl.trim().isEmpty() && !fallbackUrl.trim().equals(primaryUrl)) {
                RequestBuilder<Drawable> fallbackRequest = Glide.with(imageView)
                        .asDrawable()
                        .load(fallbackUrl.trim())
                        .apply(imageOptions)
                        .thumbnail(0.25f);
                mainRequest = mainRequest.error(fallbackRequest);
            }

            mainRequest.into(imageView);
        } else if (fallbackUrl != null && !fallbackUrl.trim().isEmpty()) {
            Glide.with(imageView)
                    .load(fallbackUrl.trim())
                    .apply(imageOptions)
                    .thumbnail(0.25f)
                    .into(imageView);
        } else {
            imageView.setImageResource(R.drawable.placeholder);
        }
    }

    private double sanitizePrice(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value) || value < 0) return 0.0;
        return value;
    }

    private String formatPrice(double price) {
        long roundedPrice = Math.round(price);
        return "₹" + roundedPrice;
    }

    public void updateList(List<Product> newList) {
        productList.clear();
        if (newList != null) {
            productList.addAll(newList);
        }
        notifyDataSetChanged();
    }

    @Override
    public int getItemCount() {
        return productList.size();
    }

    @Override
    public void onViewRecycled(@NonNull ProductViewHolder holder) {
        super.onViewRecycled(holder);
        if (holder.productImageView != null) {
            Glide.with(holder.productImageView).clear(holder.productImageView);
        }
    }

    public static class ProductViewHolder extends RecyclerView.ViewHolder {
        final ImageView productImageView;
        final TextView productBrand;
        final TextView productName;
        final TextView productPrice;
        final TextView productMRP;
        final TextView productDiscount;
        final TextView productRating; // Added reference

        public ProductViewHolder(@NonNull View itemView) {
            super(itemView);
            productImageView = itemView.findViewById(R.id.productImageView);
            productBrand = itemView.findViewById(R.id.productBrand); // Will be null for item_product.xml
            productName = itemView.findViewById(R.id.productName);
            productPrice = itemView.findViewById(R.id.productPrice);
            productMRP = itemView.findViewById(R.id.productMRP);
            productDiscount = itemView.findViewById(R.id.productDiscount);
            productRating = itemView.findViewById(R.id.productRating); // Will map to XML rating
        }
    }
}
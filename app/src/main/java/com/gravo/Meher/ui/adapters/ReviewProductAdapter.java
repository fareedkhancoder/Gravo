package com.gravo.Meher.ui.adapters;

import android.content.Context;
import android.text.TextUtils;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.RatingBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.gravo.Meher.R;
import com.gravo.Meher.models.ReviewItem;

import java.util.ArrayList;
import java.util.List;

public class ReviewProductAdapter extends RecyclerView.Adapter<ReviewProductAdapter.Holder> {
    private final Context context;
    private final List<ReviewItem> items = new ArrayList<>();
    public ReviewProductAdapter(Context context) { this.context = context; }
    public void submitList(List<ReviewItem> value) {
        items.clear();
        if (value != null) items.addAll(value);
        notifyDataSetChanged();
    }
    @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        return new Holder(LayoutInflater.from(context).inflate(R.layout.item_product_review, parent, false));
    }
    @Override public void onBindViewHolder(@NonNull Holder holder, int position) { holder.bind(items.get(position)); }
    @Override public int getItemCount() { return items.size(); }
    final class Holder extends RecyclerView.ViewHolder {
        private final android.widget.ImageView image;
        private final TextView name, variant, state;
        private final RatingBar rating;
        private final EditText text;
        private TextWatcher textWatcher;
        Holder(View view) {
            super(view);
            image = view.findViewById(R.id.ivReviewProduct);
            name = view.findViewById(R.id.tvReviewProductName);
            variant = view.findViewById(R.id.tvReviewProductVariant);
            state = view.findViewById(R.id.tvReviewState);
            rating = view.findViewById(R.id.reviewRating);
            text = view.findViewById(R.id.reviewText);
        }
        void bind(ReviewItem item) {
            name.setText(item.getName());
            variant.setText(TextUtils.isEmpty(item.getVariant()) ? "Purchased product" : item.getVariant());
            variant.setVisibility(TextUtils.isEmpty(item.getVariant()) ? View.GONE : View.VISIBLE);
            Glide.with(image).load(item.getImageUrl()).placeholder(R.drawable.placeholder_image).centerCrop().into(image);
            rating.setRating(item.getRating());
            rating.setIsIndicator(item.isSubmitted() || item.isSaving());
            if (textWatcher != null) text.removeTextChangedListener(textWatcher);
            text.setText(item.getText());
            text.setEnabled(!item.isSubmitted() && !item.isSaving());
            state.setText(item.isSubmitted() ? "Reviewed" : (item.isSaving() ? "Saving…" : "Your review"));
            rating.setOnRatingBarChangeListener((bar, value, fromUser) -> {
                if (fromUser) item.setRating(Math.round(value));
            });
            textWatcher = new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    item.setText(s.toString());
                }
                @Override public void afterTextChanged(Editable s) {}
            };
            text.addTextChangedListener(textWatcher);
        }
    }
}

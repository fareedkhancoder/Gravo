package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.gravo.Meher.ui.adapters.ReviewProductAdapter;
import com.gravo.Meher.ui.viewmodels.ReviewViewModel;
import com.gravo.Meher.models.Order;

public class ReviewActivity extends AppCompatActivity {
    public static final String EXTRA_ORDER_ID = "ORDER_ID";
    private ReviewProductAdapter adapter;
    private ReviewViewModel viewModel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_review);
        String orderId = getIntent().getStringExtra(EXTRA_ORDER_ID);
        if (orderId == null || orderId.trim().isEmpty()) {
            Toast.makeText(this, "Order unavailable.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        ((com.google.android.material.appbar.MaterialToolbar) findViewById(R.id.reviewToolbar))
                .setNavigationOnClickListener(v -> finish());
        RecyclerView list = findViewById(R.id.reviewProducts);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ReviewProductAdapter(this);
        list.setAdapter(adapter);
        viewModel = new ViewModelProvider(this).get(ReviewViewModel.class);
        viewModel.getItems().observe(this, items -> adapter.submitList(items));
        viewModel.getLoading().observe(this, loading ->
                findViewById(R.id.reviewLoading).setVisibility(Boolean.TRUE.equals(loading) ? View.VISIBLE : View.GONE));
        viewModel.getError().observe(this, error -> {
            if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        });
        viewModel.getMessage().observe(this, message -> {
            if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        });
        findViewById(R.id.btnSubmitReviews).setOnClickListener(v -> {
            v.setEnabled(false);
            viewModel.submitAll(orderId);
            v.postDelayed(() -> v.setEnabled(true), 700);
        });
        viewModel.load(orderId);
    }
}

package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider; // Important Import
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.firebase.auth.FirebaseAuth;
import com.gravo.Meher.models.Order;
import com.gravo.Meher.ui.viewmodels.OrdersViewModel;
import com.gravo.Meher.ui.adapters.OrderAdapter;

public class MyOrdersActivity extends AppCompatActivity implements OrderAdapter.OnOrderClickListener {

    private OrderAdapter orderAdapter;
    private OrdersViewModel ordersViewModel; // Reference to ViewModel
    // You might need to add a ProgressBar to your XML layout for better UX
    private ProgressBar loadingIndicator;
    private View emptyState;
    private View errorState;
    private TextView errorMessage;
    private String userId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_my_orders);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (view, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(
                    systemBars.left,
                    systemBars.top,
                    systemBars.right,
                    systemBars.bottom
            );
            return insets;
        });



        // 1. Setup UI
        LinearLayout toolbar = findViewById(R.id.toolbar);
        ImageView backbtn = findViewById(R.id.btnBack);
        backbtn.setOnClickListener(v -> {
            onBackPressed();
        });

        RecyclerView ordersRecyclerView = findViewById(R.id.ordersRecyclerView);
        loadingIndicator = findViewById(R.id.ordersLoading);
        emptyState = findViewById(R.id.ordersEmpty);
        errorState = findViewById(R.id.ordersError);
        errorMessage = findViewById(R.id.ordersErrorMessage);
        findViewById(R.id.ordersRetry).setOnClickListener(v -> loadOrders());
        ordersRecyclerView.setLayoutManager(new LinearLayoutManager(this));

        orderAdapter = new OrderAdapter(this, this);
        ordersRecyclerView.setAdapter(orderAdapter);

        // 2. Initialize ViewModel
        ordersViewModel = new ViewModelProvider(this).get(OrdersViewModel.class);

        // 3. Observe Data (This code runs whenever data changes)
        ordersViewModel.getOrders().observe(this, orderList -> {
            // Update the UI
            orderAdapter.submitList(orderList);
            loadingIndicator.setVisibility(View.GONE);
            errorState.setVisibility(View.GONE);
            emptyState.setVisibility(orderList == null || orderList.isEmpty() ? View.VISIBLE : View.GONE);
        });

        ordersViewModel.getErrorMessage().observe(this, error -> {
            loadingIndicator.setVisibility(View.GONE);
            errorState.setVisibility(View.VISIBLE);
            errorMessage.setText(error == null ? "Could not load your orders." : error);
        });

        // 4. Trigger the fetch
        userId = FirebaseAuth.getInstance().getCurrentUser() != null
                ? FirebaseAuth.getInstance().getCurrentUser().getUid()
                : null;

        loadOrders();
    }

    private void loadOrders() {
        if (userId != null) {
            loadingIndicator.setVisibility(View.VISIBLE);
            ordersViewModel.loadOrders(userId);
        } else {
            errorState.setVisibility(View.VISIBLE);
            errorMessage.setText("Please sign in to view your orders.");
        }
    }

    @Override
    public void onOrderClick(Order order) {
        Intent intent = new Intent(MyOrdersActivity.this, OrderTrackActivity.class);
        intent.putExtra("ORDER_ID", order.getOrderId());
        startActivity(intent);
    }

    @Override
    public void onRateProducts(Order order) {
        Intent intent = new Intent(this, ReviewActivity.class);
        intent.putExtra(ReviewActivity.EXTRA_ORDER_ID, order.getOrderId());
        startActivity(intent);
    }
}
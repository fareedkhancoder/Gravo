package com.gravo.Meher.ui.viewmodels;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import com.google.firebase.firestore.ListenerRegistration;
import com.gravo.Meher.models.Order;
import com.gravo.Meher.data.repository.OrderRepository;
import java.util.List;

public class OrdersViewModel extends ViewModel {

    private final OrderRepository repository;
    private final MutableLiveData<List<Order>> orders = new MutableLiveData<>();
    private final MutableLiveData<String> errorMessage = new MutableLiveData<>();
    private final MutableLiveData<Boolean> isLoading = new MutableLiveData<>();
    private ListenerRegistration registration;

    public OrdersViewModel() {
        repository = new OrderRepository();
    }

    // This method is called by the UI
    public void loadOrders(String userId) {
        isLoading.setValue(true);
        if (registration != null) registration.remove();
        registration = repository.listenOrders(userId, orders, errorMessage);
    }

    // Getters for the UI to observe
    public LiveData<List<Order>> getOrders() {
        return orders;
    }

    public LiveData<String> getErrorMessage() {
        return errorMessage;
    }

    public LiveData<Boolean> getIsLoading() {
        return isLoading;
    }

    public void retry(String userId) {
        loadOrders(userId);
    }

    @Override
    protected void onCleared() {
        if (registration != null) registration.remove();
        super.onCleared();
    }
}
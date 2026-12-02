package com.gravo.Meher.ui.viewmodels;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import com.gravo.Meher.data.repository.ReviewRepository;
import com.gravo.Meher.models.ReviewItem;

import java.util.List;

public class ReviewViewModel extends ViewModel {
    private final ReviewRepository repository = new ReviewRepository();
    private final MutableLiveData<List<ReviewItem>> items = new MutableLiveData<>();
    private final MutableLiveData<Boolean> loading = new MutableLiveData<>(false);
    private final MutableLiveData<String> error = new MutableLiveData<>();
    private final MutableLiveData<String> message = new MutableLiveData<>();
    private int pending;

    public LiveData<List<ReviewItem>> getItems() { return items; }
    public LiveData<Boolean> getLoading() { return loading; }
    public LiveData<String> getError() { return error; }
    public LiveData<String> getMessage() { return message; }

    public void load(String orderId) {
        loading.setValue(true);
        repository.load(orderId, new ReviewRepository.LoadCallback() {
            @Override public void onSuccess(List<ReviewItem> value) {
                items.postValue(value);
                loading.postValue(false);
            }
            @Override public void onError(String value) {
                error.postValue(value);
                loading.postValue(false);
            }
        });
    }

    public void submitAll(String orderId) {
        List<ReviewItem> value = items.getValue();
        if (value == null || value.isEmpty()) {
            error.setValue("There are no eligible products to review.");
            return;
        }
        pending = 0;
        for (ReviewItem item : value) {
            if (!item.isSubmitted()) {
                if (item.getRating() < 1 || item.getRating() > 5) {
                    error.setValue("Please choose a rating for every product.");
                    return;
                }
                if (item.getText().length() > 1000) {
                    error.setValue("Reviews must be 1000 characters or less.");
                    return;
                }
                pending++;
            }
        }
        if (pending == 0) {
            message.setValue("All products are already reviewed.");
            return;
        }
        for (ReviewItem item : value) {
            if (item.isSubmitted()) continue;
            item.setSaving(true);
            repository.submit(orderId, item, new ReviewRepository.SubmitCallback() {
                @Override public void onSuccess() {
                    item.setSaving(false);
                    item.setSubmitted(true);
                    pending--;
                    items.postValue(items.getValue());
                    if (pending == 0) message.postValue("Your reviews were saved.");
                }
                @Override public void onError(String value) {
                    item.setSaving(false);
                    items.postValue(items.getValue());
                    error.postValue(value);
                }
            });
        }
        items.setValue(value);
    }
}

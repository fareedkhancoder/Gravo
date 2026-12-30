package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.gravo.Meher.data.repository.ProductRepository;
import com.gravo.Meher.data.local.LocalCartManager;
import com.gravo.Meher.models.Product;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import com.gravo.Meher.ui.adapters.SearchProductListAdapter;
import com.gravo.Meher.MyApplication;

public class SearchActivity extends AppCompatActivity implements SearchProductListAdapter.OnSearchProductActionListener {

    private static final int REQUEST_CODE_SPEECH_INPUT = 101;
    private static final String SEARCH_HISTORY = "SearchHistory";
    private static final String TAG = "SearchActivity";

    private EditText searchEditText;
    private ImageView btnClearSearch;
    private ImageView btnMic;
    private View btnCartContainer;
    private TextView tvCartBadge, tvCartValue;
    private final LocalCartManager.CartChangeListener cartChangeListener = this::updateCartBadgeCount;

    private TextView tvSearchSummaryTitle;
    private TextView tvSearchSummaryCount;
    private TextView tvSortButton;
    private View filterScrollView;

    private LinearLayout chipFilters;
    private LinearLayout chipBrand;
    private LinearLayout chipPrice;
    private LinearLayout chipRating;
    private LinearLayout chipOffers;
    private TextView tvChipBrandText;
    private TextView tvChipPriceText;

    private RecyclerView searchResultsRecyclerView;
    private SearchProductListAdapter productListAdapter;
    private List<Product> rawSearchResults = new ArrayList<>();
    private List<Product> displayedSearchResults = new ArrayList<>();

    private ListView suggestionsListView;
    private ArrayAdapter<String> suggestionsAdapter;
    private List<String> suggestionsList = new ArrayList<>();
    private ProgressBar searchProgressBar;
    private LinearLayout emptyStateContainer;

    private SharedPreferences sharedPreferences;

    // Active Filter & Sort State
    private String currentSortMode = "RELEVANCE"; // RELEVANCE, PRICE_LOW, PRICE_HIGH, RATING_HIGH, DISCOUNT_HIGH
    private boolean isRating4PlusFilterActive = false;
    private boolean isOffersFilterActive = false;
    private String selectedBrandFilter = null;
    private Double maxPriceFilter = null;

    private static class SearchResult {
        Product product;
        int score;

        SearchResult(Product product, int score) {
            this.product = product;
            this.score = score;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_search);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        sharedPreferences = getSharedPreferences(SEARCH_HISTORY, MODE_PRIVATE);

        initViews();
        setupListeners();
        updateCartBadgeCount();

        searchEditText.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(searchEditText, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateCartBadgeCount();
    }

    private void initViews() {
        ImageView back_btn = findViewById(R.id.back_btn);
        back_btn.setOnClickListener(v -> finish());

        searchEditText = findViewById(R.id.searchEditText);
        btnClearSearch = findViewById(R.id.btnClearSearch);
        btnMic = findViewById(R.id.btnMic);
        btnCartContainer = findViewById(R.id.btnCartContainer);
        tvCartBadge = findViewById(R.id.tvCartBadge);
        tvCartValue = findViewById(R.id.tvCartValue);
        LocalCartManager.addCartChangeListener(cartChangeListener);

        tvSearchSummaryTitle = findViewById(R.id.tvSearchSummaryTitle);
        tvSearchSummaryCount = findViewById(R.id.tvSearchSummaryCount);
        tvSortButton = findViewById(R.id.tvSortButton);
        filterScrollView = findViewById(R.id.filterScrollView);
        updateSortAndFilterVisibility(false);

        chipFilters = findViewById(R.id.chipFilters);
        chipBrand = findViewById(R.id.chipBrand);
        chipPrice = findViewById(R.id.chipPrice);
        chipRating = findViewById(R.id.chipRating);
        chipOffers = findViewById(R.id.chipOffers);
        tvChipBrandText = findViewById(R.id.tvChipBrandText);
        tvChipPriceText = findViewById(R.id.tvChipPriceText);

        searchResultsRecyclerView = findViewById(R.id.searchResultsRecyclerView);
        suggestionsListView = findViewById(R.id.suggestionsListView);
        searchProgressBar = findViewById(R.id.searchProgressBar);
        emptyStateContainer = findViewById(R.id.emptyStateContainer);

        // RecyclerView setup with vertical layout manager
        searchResultsRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        productListAdapter = new SearchProductListAdapter(this, displayedSearchResults, this);
        searchResultsRecyclerView.setAdapter(productListAdapter);

        // Suggestions setup
        suggestionsAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, suggestionsList);
        suggestionsListView.setAdapter(suggestionsAdapter);
    }

    private void setupListeners() {
        // Search Input Action
        searchEditText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String query = v.getText().toString().trim();
                if (!query.isEmpty()) {
                    performSearch(query);
                    saveSearchQuery(query);
                }
                return true;
            }
            return false;
        });

        // Typing Listener
        searchEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String text = s.toString();
                btnClearSearch.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
                btnMic.setVisibility(text.isEmpty() ? View.VISIBLE : View.GONE);

                if (text.isEmpty()) {
                    suggestionsListView.setVisibility(View.GONE);
                    searchResultsRecyclerView.setVisibility(View.VISIBLE);
                } else {
                    showSuggestionsFromHistory(text);
                }
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        // Clear Search Button
        btnClearSearch.setOnClickListener(v -> {
            searchEditText.setText("");
            rawSearchResults.clear();
            displayedSearchResults.clear();
            productListAdapter.notifyDataSetChanged();
            updateSortAndFilterVisibility(false);
            tvSearchSummaryTitle.setText("Search results");
            tvSearchSummaryCount.setText("0 products found");
            emptyStateContainer.setVisibility(View.GONE);
        });

        // Mic / Voice Search
        btnMic.setOnClickListener(v -> startVoiceSearch());

        // Suggestions Click
        suggestionsListView.setOnItemClickListener((parent, view, position, id) -> {
            String query = suggestionsAdapter.getItem(position);
            searchEditText.setText(query);
            searchEditText.setSelection(query.length());
            performSearch(query);
            saveSearchQuery(query);
        });

        // Cart Button Click
        btnCartContainer.setOnClickListener(v -> {
            Intent intent = new Intent(this, MainActivity.class);
            intent.putExtra("NAVIGATE_TO", "CART");
            startActivity(intent);
        });

        // Sort Dropdown Button
        tvSortButton.setOnClickListener(v -> showSortPopupMenu(v));

        // Filter Chips
        chipFilters.setOnClickListener(v -> resetAllFilters());

        chipRating.setOnClickListener(v -> {
            isRating4PlusFilterActive = !isRating4PlusFilterActive;
            chipRating.setBackgroundResource(isRating4PlusFilterActive ? R.drawable.bg_search_chip_selected : R.drawable.bg_search_chip);
            applyFiltersAndSorting();
        });

        chipOffers.setOnClickListener(v -> {
            isOffersFilterActive = !isOffersFilterActive;
            chipOffers.setBackgroundResource(isOffersFilterActive ? R.drawable.bg_search_chip_selected : R.drawable.bg_search_chip);
            applyFiltersAndSorting();
        });

        chipBrand.setOnClickListener(v -> showBrandFilterMenu(v));

        chipPrice.setOnClickListener(v -> showPriceFilterMenu(v));
    }

    private void updateCartBadgeCount() {
        LocalCartManager.updateCartButton(this, btnCartContainer, tvCartBadge, tvCartValue);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        LocalCartManager.removeCartChangeListener(cartChangeListener);
    }

    private void startVoiceSearch() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault());
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak product name or brand...");
        try {
            startActivityForResult(intent, REQUEST_CODE_SPEECH_INPUT);
        } catch (Exception e) {
            Toast.makeText(this, "Voice search is not supported on this device", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CODE_SPEECH_INPUT && resultCode == RESULT_OK && data != null) {
            ArrayList<String> result = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (result != null && !result.isEmpty()) {
                String spokenText = result.get(0);
                searchEditText.setText(spokenText);
                searchEditText.setSelection(spokenText.length());
                performSearch(spokenText);
                saveSearchQuery(spokenText);
            }
        }
    }

    private void showSuggestionsFromHistory(String text) {
        Set<String> history = sharedPreferences.getStringSet(SEARCH_HISTORY, new HashSet<>());
        suggestionsList.clear();
        for (String query : history) {
            if (query != null && query.toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT))) {
                suggestionsList.add(query);
            }
        }

        if (suggestionsList.isEmpty()) {
            suggestionsListView.setVisibility(View.GONE);
        } else {
            suggestionsListView.setVisibility(View.VISIBLE);
            searchResultsRecyclerView.setVisibility(View.GONE);
            suggestionsAdapter.notifyDataSetChanged();
        }
    }

    private void saveSearchQuery(String query) {
        if (query == null || query.trim().isEmpty()) return;
        Set<String> history = new HashSet<>(sharedPreferences.getStringSet(SEARCH_HISTORY, new HashSet<>()));
        history.add(query.trim());
        sharedPreferences.edit().putStringSet(SEARCH_HISTORY, history).apply();
    }

    private void performSearch(String query) {
        suggestionsListView.setVisibility(View.GONE);
        searchResultsRecyclerView.setVisibility(View.VISIBLE);
        emptyStateContainer.setVisibility(View.GONE);
        updateSortAndFilterVisibility(false);

        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchEditText.getWindowToken(), 0);
        }

        searchProgressBar.setVisibility(View.VISIBLE);
        rawSearchResults.clear();
        displayedSearchResults.clear();
        productListAdapter.notifyDataSetChanged();

        tvSearchSummaryTitle.setText(String.format(Locale.ROOT, "Search results for \"%s\"", query));

        List<String> searchKeywords = Arrays.asList(query.toLowerCase(Locale.ROOT).split("\\s+"));

        MyApplication.getProductRepository().searchProducts(searchKeywords, new ProductRepository.ProductsCallback() {
            @Override
            public void onSuccess(List<Product> products) {
                List<SearchResult> rankedResults = new ArrayList<>();
                for (Product product : products) {
                    if (product == null) continue;
                    int score = 0;
                    String name = product.getName() != null ? product.getName().toLowerCase(Locale.ROOT) : "";
                    String brand = product.getBrand() != null ? product.getBrand().toLowerCase(Locale.ROOT) : "";
                    String desc = product.getDescription() != null ? product.getDescription().toLowerCase(Locale.ROOT) : "";
                    List<String> tags = product.getTagsLowercase();

                    for (String keyword : searchKeywords) {
                        if (keyword == null || keyword.trim().isEmpty()) continue;
                        String kw = keyword.trim();
                        if (name.contains(kw)) score += 3;
                        if (brand.contains(kw)) score += 2;
                        if (desc.contains(kw)) score += 1;
                        if (tags != null) {
                            for (String tag : tags) {
                                if (tag != null && tag.toLowerCase(Locale.ROOT).contains(kw)) score += 2;
                            }
                        }
                    }
                    rankedResults.add(new SearchResult(product, score));
                }

                Collections.sort(rankedResults, (o1, o2) -> Integer.compare(o2.score, o1.score));
                rawSearchResults.clear();
                for (SearchResult result : rankedResults) {
                    rawSearchResults.add(result.product);
                }

                updateSortAndFilterVisibility(rawSearchResults.size() > 10);
                applyFiltersAndSorting();
                searchProgressBar.setVisibility(View.GONE);
            }

            @Override
            public void onFailure(Exception error) {
                searchProgressBar.setVisibility(View.GONE);
                updateSortAndFilterVisibility(false);
                tvSearchSummaryCount.setText("0 products found");
                emptyStateContainer.setVisibility(View.VISIBLE);
                Log.w(TAG, "Error searching products", error);
            }
        });
    }

    private void updateSortAndFilterVisibility(boolean visible) {
        int visibility = visible ? View.VISIBLE : View.GONE;
        tvSortButton.setVisibility(visibility);
        filterScrollView.setVisibility(visibility);
    }

    private void applyFiltersAndSorting() {
        List<Product> filtered = new ArrayList<>();

        for (Product product : rawSearchResults) {
            if (product == null) continue;

            // Rating Filter (4??? & above)
            if (isRating4PlusFilterActive) {
                Double rating = product.getAverageRating();
                if (rating == null || rating < 4.0) continue;
            }

            // Offers Filter
            if (isOffersFilterActive) {
                double discount = product.getDiscountPercent();
                Double mrp = product.getMRP();
                if (discount <= 0 && (mrp == null || mrp <= product.getPrice())) continue;
            }

            // Brand Filter
            if (selectedBrandFilter != null) {
                String b = product.getBrand();
                if (b == null || !b.equalsIgnoreCase(selectedBrandFilter)) continue;
            }

            // Price Filter
            if (maxPriceFilter != null) {
                if (product.getPrice() > maxPriceFilter) continue;
            }

            filtered.add(product);
        }

        // Apply Sorting
        if ("PRICE_LOW".equals(currentSortMode)) {
            Collections.sort(filtered, (p1, p2) -> Double.compare(p1.getPrice(), p2.getPrice()));
        } else if ("PRICE_HIGH".equals(currentSortMode)) {
            Collections.sort(filtered, (p1, p2) -> Double.compare(p2.getPrice(), p1.getPrice()));
        } else if ("RATING_HIGH".equals(currentSortMode)) {
            Collections.sort(filtered, (p1, p2) -> {
                double r1 = p1.getAverageRating() != null ? p1.getAverageRating() : 0.0;
                double r2 = p2.getAverageRating() != null ? p2.getAverageRating() : 0.0;
                return Double.compare(r2, r1);
            });
        } else if ("DISCOUNT_HIGH".equals(currentSortMode)) {
            Collections.sort(filtered, (p1, p2) -> Double.compare(p2.getDiscountPercent(), p1.getDiscountPercent()));
        }

        displayedSearchResults.clear();
        displayedSearchResults.addAll(filtered);
        productListAdapter.notifyDataSetChanged();

        tvSearchSummaryCount.setText(String.format(Locale.ROOT, "%d products found", displayedSearchResults.size()));

        if (displayedSearchResults.isEmpty()) {
            emptyStateContainer.setVisibility(View.VISIBLE);
            searchResultsRecyclerView.setVisibility(View.GONE);
        } else {
            emptyStateContainer.setVisibility(View.GONE);
            searchResultsRecyclerView.setVisibility(View.VISIBLE);
        }
    }

    private void showSortPopupMenu(View anchorView) {
        PopupMenu popupMenu = new PopupMenu(this, anchorView);
        popupMenu.getMenu().add(0, 1, 0, "Relevance");
        popupMenu.getMenu().add(0, 2, 1, "Price: Low to High");
        popupMenu.getMenu().add(0, 3, 2, "Price: High to Low");
        popupMenu.getMenu().add(0, 4, 3, "Rating: High to Low");
        popupMenu.getMenu().add(0, 5, 4, "Discount: High to Low");

        popupMenu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    currentSortMode = "RELEVANCE";
                    tvSortButton.setText("Sort: Relevance");
                    break;
                case 2:
                    currentSortMode = "PRICE_LOW";
                    tvSortButton.setText("Price: Low to High");
                    break;
                case 3:
                    currentSortMode = "PRICE_HIGH";
                    tvSortButton.setText("Price: High to Low");
                    break;
                case 4:
                    currentSortMode = "RATING_HIGH";
                    tvSortButton.setText("Rating: High to Low");
                    break;
                case 5:
                    currentSortMode = "DISCOUNT_HIGH";
                    tvSortButton.setText("Discount: High to Low");
                    break;
            }
            applyFiltersAndSorting();
            return true;
        });
        popupMenu.show();
    }

    private void showBrandFilterMenu(View anchorView) {
        Set<String> brands = new HashSet<>();
        for (Product product : rawSearchResults) {
            if (product.getBrand() != null && !product.getBrand().trim().isEmpty()) {
                brands.add(product.getBrand().trim());
            }
        }
        if (brands.isEmpty()) {
            Toast.makeText(this, "No specific brands in results", Toast.LENGTH_SHORT).show();
            return;
        }

        PopupMenu popupMenu = new PopupMenu(this, anchorView);
        popupMenu.getMenu().add(0, 0, 0, "All Brands");
        int index = 1;
        for (String b : brands) {
            popupMenu.getMenu().add(0, index++, index, b);
        }
        popupMenu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 0) {
                selectedBrandFilter = null;
                tvChipBrandText.setText("Brand");
                chipBrand.setBackgroundResource(R.drawable.bg_search_chip);
            } else {
                selectedBrandFilter = item.getTitle().toString();
                tvChipBrandText.setText(selectedBrandFilter + ".");
                chipBrand.setBackgroundResource(R.drawable.bg_search_chip_selected);
            }
            applyFiltersAndSorting();
            return true;
        });
        popupMenu.show();
    }

    private void showPriceFilterMenu(View anchorView) {
        PopupMenu popupMenu = new PopupMenu(this, anchorView);
        popupMenu.getMenu().add(0, 0, 0, "All Prices");
        popupMenu.getMenu().add(0, 1, 1, "Under ₹100");
        popupMenu.getMenu().add(0, 2, 2, "Under ₹300");
        popupMenu.getMenu().add(0, 3, 3, "Under ₹500");

        popupMenu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 0:
                    maxPriceFilter = null;
                    tvChipPriceText.setText("Price");
                    chipPrice.setBackgroundResource(R.drawable.bg_search_chip);
                    break;
                case 1:
                    maxPriceFilter = 100.0;
                    tvChipPriceText.setText("Under ₹100");
                    chipPrice.setBackgroundResource(R.drawable.bg_search_chip_selected);
                    break;
                case 2:
                    maxPriceFilter = 300.0;
                    tvChipPriceText.setText("Under ₹300");
                    chipPrice.setBackgroundResource(R.drawable.bg_search_chip_selected);
                    break;
                case 3:
                    maxPriceFilter = 500.0;
                    tvChipPriceText.setText("Under ₹500");
                    chipPrice.setBackgroundResource(R.drawable.bg_search_chip_selected);
                    break;
            }
            applyFiltersAndSorting();
            return true;
        });
        popupMenu.show();
    }

    private void resetAllFilters() {
        isRating4PlusFilterActive = false;
        isOffersFilterActive = false;
        selectedBrandFilter = null;
        maxPriceFilter = null;
        currentSortMode = "RELEVANCE";

        chipRating.setBackgroundResource(R.drawable.bg_search_chip);
        chipOffers.setBackgroundResource(R.drawable.bg_search_chip);
        chipBrand.setBackgroundResource(R.drawable.bg_search_chip);
        chipPrice.setBackgroundResource(R.drawable.bg_search_chip);

        tvChipBrandText.setText("Brand");
        tvChipPriceText.setText("Price");
        tvSortButton.setText("Sort: Relevance");

        applyFiltersAndSorting();
    }

    @Override
    public void onProductClick(Product product) {
        Intent intent = new Intent(this, ProductDetailActivity.class);
        intent.putExtra("PRODUCT_ID", product.getProductId());
        startActivity(intent);
    }

    @Override
    public void onCartUpdated() {
        updateCartBadgeCount();
    }
}

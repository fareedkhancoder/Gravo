package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.Manifest;
import android.annotation.SuppressLint;
import android.content.pm.PackageManager;
import android.location.Geocoder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.ListPopupWindow;
import androidx.core.app.ActivityCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.android.gms.maps.CameraUpdateFactory;
import com.google.android.gms.maps.GoogleMap;
import com.google.android.gms.maps.SupportMapFragment;
import com.google.android.gms.maps.model.LatLng;
import com.google.android.gms.tasks.CancellationTokenSource;
import com.google.android.libraries.places.api.Places;
import com.google.android.libraries.places.api.model.AutocompletePrediction;
import com.google.android.libraries.places.api.model.AutocompleteSessionToken;
import com.google.android.libraries.places.api.model.Place;
import com.google.android.libraries.places.api.net.FetchPlaceRequest;
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest;
import com.google.android.libraries.places.api.net.PlacesClient;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.FirebaseFirestore;
import com.gravo.Meher.models.Address;
import com.gravo.Meher.ui.viewmodels.AddEditAddressViewModel;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import com.gravo.Meher.utils.CustomerEntryRouter;

public class AddEditAddressActivity extends AppCompatActivity {

    private static final String TAG = "AddEditAddress";

    private static final double FALLBACK_LAT = 28.5333;
    private static final double FALLBACK_LNG = 79.5833;
    private static final float MAP_ZOOM = 16f;
    private static final long SEARCH_DEBOUNCE_MS = 400L;

    private AddEditAddressViewModel viewModel;
    private FusedLocationProviderClient fusedLocationClient;
    private PlacesClient placesClient;
    private AutocompleteSessionToken sessionToken;
    private CancellationTokenSource locationCancellationSource;

    private GoogleMap googleMap;
    private boolean isMapMode = false;
    private boolean hasMapLocation = false;

    private FrameLayout mapContainer;
    private View pincodeUseMyLocationContainer;
    private View stateCityContainer;
    private View addressTypeContainer;

    private TextView tvSelectedAddress;
    private TextView tvAddAlternatePhone;
    private TextInputEditText fullNameEditText;
    private TextInputEditText phoneEditText;
    private TextInputEditText pincodeEditText;
    private TextInputEditText stateEditText;
    private TextInputEditText cityEditText;
    private TextInputEditText houseNoEditText;
    private TextInputEditText roadAreaEditText;
    private TextInputEditText alternatePhoneEditText;

    private TextInputLayout pincodeLayout;
    private TextInputLayout houseNoLayout;
    private TextInputLayout roadAreaLayout;
    private TextInputLayout alternatePhoneLayout;

    private MaterialButton btnUseMyLocation;
    private MaterialButton btnHome;
    private MaterialButton btnWork;
    private MaterialButton saveAddressButton;
    private FloatingActionButton btnCurrentLocation;
    private MaterialToolbar toolbar;

    private ViewGroup originalButtonParent;
    private int originalButtonIndex = -1;
    private ViewGroup.LayoutParams originalButtonLayoutParams;

    private boolean isEditMode = false;
    private String addressIdToEdit;
    private String selectedType = "HOME";
    private final boolean isDefaultAddress = false;

    private double savedLat = 0.0;
    private double savedLng = 0.0;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable searchRunnable;
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private final List<AutocompletePrediction> currentPredictions = new ArrayList<>();
    private boolean isUpdatingMapAddress = false;

    private ListPopupWindow statePopup;
    private ListPopupWindow cityPopup;
    private ListPopupWindow streetPopup;

    private final ActivityResultLauncher<String[]> locationPermissionRequest =
            registerForActivityResult(
                    new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> {
                        boolean fineGranted = Boolean.TRUE.equals(
                                result.get(Manifest.permission.ACCESS_FINE_LOCATION)
                        );
                        boolean coarseGranted = Boolean.TRUE.equals(
                                result.get(Manifest.permission.ACCESS_COARSE_LOCATION)
                        );

                        if (fineGranted || coarseGranted) {
                            loadBestAvailableLocation();
                        } else {
                            Log.d(TAG, "Location permission denied. Using fallback location.");
                            moveMapToFallbackLocation();
                        }
                    }
            );

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_edit_address);

        setupWindowInsets();

        if (!initDependencies()) {
            return;
        }

        if (!initViews()) {
            Toast.makeText(this, "Unable to initialize address screen.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        setupObservers();
        setupDropdowns();
        setupStreetAutocomplete();
        setupClickListeners();
        readIntent();
        loadUserProfileName();
    }

    private void loadUserProfileName() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null || fullNameEditText == null) return;
        if (fullNameEditText.getText() != null && !fullNameEditText.getText().toString().trim().isEmpty()) {
            return;
        }
        if (!TextUtils.isEmpty(user.getDisplayName())) {
            fullNameEditText.setText(user.getDisplayName());
            return;
        }
        FirebaseFirestore.getInstance().collection("users").document(user.getUid())
                .get().addOnSuccessListener(snapshot -> {
                    if (isFinishing() || isDestroyed()) return;
                    String name = snapshot.getString("name");
                    if (!TextUtils.isEmpty(name) && (fullNameEditText.getText() == null || fullNameEditText.getText().toString().trim().isEmpty())) {
                        fullNameEditText.setText(name);
                    }
                });
    }

    private void setupWindowInsets() {
        View main = findViewById(R.id.main);
        if (main == null) {
            Log.e(TAG, "Main layout view is missing.");
            return;
        }

        ViewCompat.setOnApplyWindowInsetsListener(main, (view, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(
                    systemBars.left,
                    systemBars.top,
                    systemBars.right,
                    systemBars.bottom
            );
            return insets;
        });
    }

    private boolean initDependencies() {
        try {
            viewModel = new ViewModelProvider(this).get(AddEditAddressViewModel.class);
            fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);

            if (!Places.isInitialized()) {
                String mapsKey = getString(R.string.google_maps_key);
                if (mapsKey == null || mapsKey.trim().isEmpty()) {
                    Log.e(TAG, "google_maps_key is empty.");
                    placesClient = null;
                } else {
                    Places.initializeWithNewPlacesApiEnabled(
                            getApplicationContext(),
                            mapsKey
                    );
                }
            }

            if (Places.isInitialized()) {
                placesClient = Places.createClient(this);
                sessionToken = AutocompleteSessionToken.newInstance();
            }

            return viewModel != null && fusedLocationClient != null;
        } catch (Exception e) {
            Log.e(TAG, "Failed to initialize dependencies.", e);
            return false;
        }
    }

    private boolean initViews() {
        toolbar = findViewById(R.id.toolbarAddEditAddress);
        fullNameEditText = findViewById(R.id.fullNameEditText);
        phoneEditText = findViewById(R.id.phoneEditText);
        pincodeEditText = findViewById(R.id.pincodeEditText);
        stateEditText = findViewById(R.id.stateEditText);
        cityEditText = findViewById(R.id.cityEditText);
        houseNoEditText = findViewById(R.id.houseNoEditText);
        roadAreaEditText = findViewById(R.id.roadAreaEditText);
        pincodeLayout = findViewById(R.id.pincodeLayout);
        houseNoLayout = findViewById(R.id.houseNoLayout);
        roadAreaLayout = findViewById(R.id.roadAreaLayout);
        alternatePhoneEditText = findViewById(R.id.alternatePhoneEditText);
        alternatePhoneLayout = findViewById(R.id.alternatePhoneLayout);

        tvAddAlternatePhone = findViewById(R.id.tvAddAlternatePhone);
        tvSelectedAddress = findViewById(R.id.tvSelectedAddress);

        btnUseMyLocation = findViewById(R.id.btnUseMyLocation);
        btnCurrentLocation = findViewById(R.id.btnCurrentLocation);
        btnHome = findViewById(R.id.btnHome);
        btnWork = findViewById(R.id.btnWork);
        saveAddressButton = findViewById(R.id.saveAddressButton);

        mapContainer = findViewById(R.id.mapContainer);
        pincodeUseMyLocationContainer = findViewById(R.id.pincodeUseMyLocationContainer);
        stateCityContainer = findViewById(R.id.stateCityContainer);
        addressTypeContainer = findViewById(R.id.addressTypeContainer);

        if (toolbar == null
                || fullNameEditText == null
                || phoneEditText == null
                || pincodeEditText == null
                || stateEditText == null
                || cityEditText == null
                || houseNoEditText == null
                || roadAreaEditText == null
                || alternatePhoneEditText == null
                || alternatePhoneLayout == null
                || tvAddAlternatePhone == null
                || tvSelectedAddress == null
                || btnUseMyLocation == null
                || btnCurrentLocation == null
                || btnHome == null
                || btnWork == null
                || saveAddressButton == null
                || mapContainer == null
                || pincodeUseMyLocationContainer == null
                || pincodeLayout == null
                || stateCityContainer == null
                || houseNoLayout == null
                || roadAreaLayout == null
                || addressTypeContainer == null) {

            Log.e(TAG, "One or more required views are missing from activity_add_edit_address.xml.");
            return false;
        }

        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        toolbar.setNavigationOnClickListener(v -> {
            if (isMapMode) {
                enterManualMode();
            } else {
                getOnBackPressedDispatcher().onBackPressed();
            }
        });

        originalButtonParent = (ViewGroup) btnUseMyLocation.getParent();
        if (originalButtonParent == null) {
            Log.e(TAG, "Select on Map button has no parent.");
            return false;
        }

        originalButtonIndex = originalButtonParent.indexOfChild(btnUseMyLocation);
        originalButtonLayoutParams = btnUseMyLocation.getLayoutParams();

        if (originalButtonIndex < 0 || originalButtonLayoutParams == null) {
            Log.e(TAG, "Unable to preserve Select on Map button layout params.");
            return false;
        }

        updateTypeSelectionUI();
        return true;
    }

    private void setupObservers() {
        viewModel.getSaveSuccess().observe(this, success -> {
            if (!Boolean.TRUE.equals(success) || isFinishing() || isDestroyed()) {
                return;
            }

            Toast.makeText(this, "Address saved successfully!", Toast.LENGTH_SHORT).show();
            if (getIntent().getBooleanExtra("ONBOARDING", false)) {
                CustomerEntryRouter.restartForHome(this,
                        getIntent().getBooleanExtra("ENTRY_OPEN_CART", false));
                return;
            }
            setResult(RESULT_OK);
            finish();
        });

        viewModel.getErrorMessage().observe(this, error -> {
            if (saveAddressButton == null || error == null || error.trim().isEmpty()) {
                return;
            }

            saveAddressButton.setEnabled(true);
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        });
    }

    private void setupDropdowns() {
        List<String> states = Arrays.asList(
                "Uttar Pradesh", "Delhi", "Uttarakhand", "Haryana", "Punjab",
                "Maharashtra", "Karnataka", "Tamil Nadu", "Gujarat", "Rajasthan"
        );
        statePopup = new ListPopupWindow(this);
        statePopup.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, states));
        statePopup.setAnchorView(stateEditText);
        statePopup.setOnItemClickListener((parent, view, position, id) -> {
            stateEditText.setText(states.get(position));
            statePopup.dismiss();
        });
        stateEditText.setOnClickListener(v -> {
            dismissAllPopups();
            statePopup.show();
        });

        List<String> cities = Arrays.asList(
                "Bareilly", "Delhi", "Noida", "Gurugram", "Lucknow",
                "Kanpur", "Dehradun", "Mumbai", "Bengaluru", "Jaipur"
        );
        cityPopup = new ListPopupWindow(this);
        cityPopup.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, cities));
        cityPopup.setAnchorView(cityEditText);
        cityPopup.setOnItemClickListener((parent, view, position, id) -> {
            cityEditText.setText(cities.get(position));
            cityPopup.dismiss();
        });
        cityEditText.setOnClickListener(v -> {
            dismissAllPopups();
            cityPopup.show();
        });
    }

    private void setupStreetAutocomplete() {
        streetPopup = new ListPopupWindow(this);
        streetPopup.setAnchorView(roadAreaEditText);

        roadAreaEditText.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (isUpdatingMapAddress) return;
                if (searchRunnable != null) handler.removeCallbacks(searchRunnable);
                String query = s != null ? s.toString().trim() : "";
                if (query.length() < 3 || placesClient == null) {
                    dismissPopup(streetPopup);
                    return;
                }
                searchRunnable = () -> fetchAutocompletePredictions(query);
                handler.postDelayed(searchRunnable, SEARCH_DEBOUNCE_MS);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        streetPopup.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= currentPredictions.size()) return;
            AutocompletePrediction prediction = currentPredictions.get(position);
            roadAreaEditText.setText(prediction.getPrimaryText(null));
            dismissPopup(streetPopup);
            fetchPlaceDetails(prediction.getPlaceId());
        });
    }

    private void fetchAutocompletePredictions(String query) {
        if (placesClient == null || isFinishing() || isDestroyed()) return;
        FindAutocompletePredictionsRequest.Builder requestBuilder =
                FindAutocompletePredictionsRequest.builder()
                        .setSessionToken(sessionToken)
                        .setQuery(query);

        if (hasMapLocation && isValidCoordinates(savedLat, savedLng)) {
            requestBuilder.setOrigin(new LatLng(savedLat, savedLng));
        }

        placesClient.findAutocompletePredictions(requestBuilder.build())
                .addOnSuccessListener(response -> {
                    if (isFinishing() || isDestroyed()) return;
                    currentPredictions.clear();
                    currentPredictions.addAll(response.getAutocompletePredictions());
                    List<String> labels = new ArrayList<>();
                    for (AutocompletePrediction p : currentPredictions) {
                        labels.add(p.getFullText(null).toString());
                    }
                    if (labels.isEmpty()) {
                        dismissPopup(streetPopup);
                        return;
                    }
                    streetPopup.setAdapter(new ArrayAdapter<>(this,
                            android.R.layout.simple_list_item_1, labels));
                    if (!streetPopup.isShowing()) {
                        streetPopup.show();
                    }
                })
                .addOnFailureListener(e -> Log.w(TAG, "Autocomplete failed", e));
    }

    private void fetchPlaceDetails(String placeId) {
        if (placesClient == null || isFinishing() || isDestroyed()) return;
        List<Place.Field> fields = Arrays.asList(
                Place.Field.LAT_LNG, Place.Field.ADDRESS_COMPONENTS, Place.Field.ADDRESS);
        FetchPlaceRequest request = FetchPlaceRequest.builder(placeId, fields)
                .setSessionToken(sessionToken)
                .build();

        placesClient.fetchPlace(request).addOnSuccessListener(response -> {
            if (isFinishing() || isDestroyed()) return;
            Place place = response.getPlace();
            if (place.getLatLng() != null) {
                savedLat = place.getLatLng().latitude;
                savedLng = place.getLatLng().longitude;
                hasMapLocation = true;
            }
            parseAddressComponents(place);
            sessionToken = AutocompleteSessionToken.newInstance();
        });
    }

    private void parseAddressComponents(Place place) {
        if (place.getAddressComponents() == null) return;
        for (com.google.android.libraries.places.api.model.AddressComponent component :
                place.getAddressComponents().asList()) {
            List<String> types = component.getTypes();
            if (types.contains("postal_code")) {
                pincodeEditText.setText(component.getName());
            } else if (types.contains("administrative_area_level_1")) {
                stateEditText.setText(component.getName());
            } else if (types.contains("locality") || types.contains("administrative_area_level_2")) {
                cityEditText.setText(component.getName());
            }
        }
    }

    private void setupClickListeners() {
        btnUseMyLocation.setOnClickListener(v -> {
            if (isMapMode) {
                enterManualMode();
            } else {
                enterMapMode();
            }
        });

        btnCurrentLocation.setOnClickListener(v -> {
            if (!isMapMode) return;
            requestPermissionThenLoadLocation();
        });

        btnHome.setOnClickListener(v -> {
            selectedType = "HOME";
            updateTypeSelectionUI();
        });

        btnWork.setOnClickListener(v -> {
            selectedType = "WORK";
            updateTypeSelectionUI();
        });

        tvAddAlternatePhone.setOnClickListener(v -> {
            tvAddAlternatePhone.setVisibility(View.GONE);
            alternatePhoneLayout.setVisibility(View.VISIBLE);
            alternatePhoneEditText.requestFocus();
        });

        alternatePhoneLayout.setEndIconOnClickListener(v -> {
            alternatePhoneEditText.setText("");
            alternatePhoneLayout.setVisibility(View.GONE);
            tvAddAlternatePhone.setVisibility(View.VISIBLE);
        });

        saveAddressButton.setOnClickListener(v -> validateAndSave());
    }

    private void readIntent() {
        Bundle extras = getIntent() != null ? getIntent().getExtras() : null;
        if (extras == null) return;
        String addressId = extras.getString("ADDRESS_ID");
        if (addressId == null || addressId.trim().isEmpty()) return;
        isEditMode = true;
        addressIdToEdit = addressId;
        toolbar.setTitle("Edit Address");
        loadAddressDetails();
    }

    private void loadAddressDetails() {
        // Implementation for loading address details if editing
    }

    private void validateAndSave() {
        dismissAllPopups();
        String fullName = fullNameEditText.getText() != null ? fullNameEditText.getText().toString().trim() : "";
        String phone = phoneEditText.getText() != null ? phoneEditText.getText().toString().trim() : "";
        String altPhone = alternatePhoneEditText.getText() != null ? alternatePhoneEditText.getText().toString().trim() : "";
        String pincode = pincodeEditText.getText() != null ? pincodeEditText.getText().toString().trim() : "";
        String state = stateEditText.getText() != null ? stateEditText.getText().toString().trim() : "";
        String city = cityEditText.getText() != null ? cityEditText.getText().toString().trim() : "";
        String houseNo = houseNoEditText.getText() != null ? houseNoEditText.getText().toString().trim() : "";
        String roadArea = roadAreaEditText.getText() != null ? roadAreaEditText.getText().toString().trim() : "";

        if (TextUtils.isEmpty(fullName)) {
            fullNameEditText.setError("Enter full name");
            fullNameEditText.requestFocus();
            return;
        }
        if (!phone.matches("[0-9]{10}")) {
            phoneEditText.setError("Enter valid 10-digit mobile number");
            phoneEditText.requestFocus();
            return;
        }
        if (!TextUtils.isEmpty(altPhone) && !altPhone.matches("[0-9]{10}")) {
            alternatePhoneEditText.setError("Enter valid 10-digit alternate number");
            alternatePhoneEditText.requestFocus();
            return;
        }
        if (!pincode.matches("[0-9]{6}")) {
            pincodeEditText.setError("Enter valid 6-digit pincode");
            pincodeEditText.requestFocus();
            return;
        }
        if (TextUtils.isEmpty(state)) {
            stateEditText.setError("Select or enter state");
            stateEditText.requestFocus();
            return;
        }
        if (TextUtils.isEmpty(city)) {
            cityEditText.setError("Select or enter city");
            cityEditText.requestFocus();
            return;
        }
        if (TextUtils.isEmpty(houseNo)) {
            houseNoEditText.setError("Enter house/flat no.");
            houseNoEditText.requestFocus();
            return;
        }
        if (TextUtils.isEmpty(roadArea)) {
            roadAreaEditText.setError("Enter road, area or colony");
            roadAreaEditText.requestFocus();
            return;
        }

        saveAddressButton.setEnabled(false);

        Address address = new Address();
        if (isEditMode) address.setAddressId(addressIdToEdit);
        address.setFullName(fullName);
        address.setPhone(phone);
        address.setAlternatePhone(altPhone);
        address.setPincode(pincode);
        address.setState(state);
        address.setCity(city);
        address.setHouseNo(houseNo);
        address.setStreet(roadArea);
        address.setType(selectedType);
        address.setDefault(isDefaultAddress);
        if (hasMapLocation && isValidCoordinates(savedLat, savedLng)) {
            address.setLatitude(savedLat);
            address.setLongitude(savedLng);
        }

        viewModel.checkServiceabilityAndSave(address, isEditMode);
    }

    private void enterMapMode() {
        if (isMapMode || mapContainer == null || btnUseMyLocation == null) return;
        dismissAllPopups();
        isMapMode = true;
        pincodeUseMyLocationContainer.setVisibility(View.GONE);
        stateCityContainer.setVisibility(View.GONE);
        houseNoLayout.setVisibility(View.GONE);
        roadAreaLayout.setVisibility(View.GONE);
        addressTypeContainer.setVisibility(View.GONE);
        mapContainer.setVisibility(View.VISIBLE);

        ViewGroup currentParent = getSafeParent(btnUseMyLocation);
        if (currentParent != null) currentParent.removeView(btnUseMyLocation);

        btnUseMyLocation.setText("Add Manually");
        FrameLayout.LayoutParams mapButtonParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        mapButtonParams.gravity = Gravity.TOP | Gravity.END;
        int margin = dpToPx(12);
        mapButtonParams.setMargins(margin, margin, margin, margin);
        mapContainer.addView(btnUseMyLocation, mapButtonParams);
        btnUseMyLocation.bringToFront();
        setupMap();
    }

    private void enterManualMode() {
        if (!isMapMode || btnUseMyLocation == null) return;
        isMapMode = false;
        ViewGroup currentParent = getSafeParent(btnUseMyLocation);
        if (currentParent != null) currentParent.removeView(btnUseMyLocation);
        restoreButtonToOriginalParent();
        btnUseMyLocation.setText("Select on Map");
        mapContainer.setVisibility(View.GONE);
        pincodeUseMyLocationContainer.setVisibility(View.VISIBLE);
        pincodeLayout.setVisibility(View.VISIBLE);
        stateCityContainer.setVisibility(View.VISIBLE);
        houseNoLayout.setVisibility(View.VISIBLE);
        roadAreaLayout.setVisibility(View.VISIBLE);
        addressTypeContainer.setVisibility(View.VISIBLE);
    }

    private void restoreButtonToOriginalParent() {
        if (originalButtonParent == null || btnUseMyLocation == null) return;
        int safeIndex = Math.max(0, Math.min(originalButtonIndex, originalButtonParent.getChildCount()));
        if (btnUseMyLocation.getParent() != null) return;
        originalButtonParent.addView(btnUseMyLocation, safeIndex, originalButtonLayoutParams);
    }

    private ViewGroup getSafeParent(View view) {
        if (view == null) return null;
        return view.getParent() instanceof ViewGroup ? (ViewGroup) view.getParent() : null;
    }

    private int dpToPx(int dp) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(dp * density);
    }

    private void updateTypeSelectionUI() {
        if (btnHome == null || btnWork == null) return;
        int greenColor = getResources().getColor(R.color.gravo_green);
        int whiteColor = getResources().getColor(R.color.white);
        int darkGrayColor = getResources().getColor(R.color.text_dark);
        int borderGrayColor = getResources().getColor(R.color.chip_border);

        if ("HOME".equals(selectedType)) {
            btnHome.setBackgroundTintList(android.content.res.ColorStateList.valueOf(greenColor));
            btnHome.setTextColor(whiteColor);
            btnHome.setStrokeColor(android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT));
            btnHome.setIconTint(android.content.res.ColorStateList.valueOf(whiteColor));

            btnWork.setBackgroundTintList(android.content.res.ColorStateList.valueOf(whiteColor));
            btnWork.setTextColor(darkGrayColor);
            btnWork.setStrokeColor(android.content.res.ColorStateList.valueOf(borderGrayColor));
            btnWork.setIconTint(android.content.res.ColorStateList.valueOf(darkGrayColor));
        } else {
            btnWork.setBackgroundTintList(android.content.res.ColorStateList.valueOf(greenColor));
            btnWork.setTextColor(whiteColor);
            btnWork.setStrokeColor(android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT));
            btnWork.setIconTint(android.content.res.ColorStateList.valueOf(whiteColor));

            btnHome.setBackgroundTintList(android.content.res.ColorStateList.valueOf(whiteColor));
            btnHome.setTextColor(darkGrayColor);
            btnHome.setStrokeColor(android.content.res.ColorStateList.valueOf(borderGrayColor));
            btnHome.setIconTint(android.content.res.ColorStateList.valueOf(darkGrayColor));
        }
    }

    @SuppressLint("MissingPermission")
    private void setupMap() {
        SupportMapFragment mapFragment = (SupportMapFragment) getSupportFragmentManager()
                .findFragmentById(R.id.mapFragment);
        if (mapFragment == null) return;
        mapFragment.getMapAsync(map -> {
            if (isFinishing() || isDestroyed()) return;
            googleMap = map;
            googleMap.getUiSettings().setZoomControlsEnabled(false);
            googleMap.getUiSettings().setMyLocationButtonEnabled(false);
            googleMap.getUiSettings().setCompassEnabled(true);

            googleMap.setOnCameraIdleListener(() -> {
                if (!isMapMode || googleMap == null) return;
                LatLng target = googleMap.getCameraPosition() != null ? googleMap.getCameraPosition().target : null;
                if (target == null || !isValidCoordinates(target.latitude, target.longitude)) return;
                savedLat = target.latitude;
                savedLng = target.longitude;
                hasMapLocation = true;
                fetchAddressFromCoordinates(target.latitude, target.longitude);
            });
            requestPermissionThenLoadLocation();
        });
    }

    private void requestPermissionThenLoadLocation() {
        if (!hasLocationPermission()) {
            locationPermissionRequest.launch(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            });
            moveMapToFallbackLocation();
            return;
        }
        loadBestAvailableLocation();
    }

    private boolean hasLocationPermission() {
        return ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    private void loadBestAvailableLocation() {
        if (!hasLocationPermission()) {
            moveMapToFallbackLocation();
            return;
        }
        locationCancellationSource = new CancellationTokenSource();
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, locationCancellationSource.getToken())
                .addOnSuccessListener(location -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (location != null && isValidCoordinates(location.getLatitude(), location.getLongitude())) {
                        moveMapToLocation(new LatLng(location.getLatitude(), location.getLongitude()));
                    } else {
                        moveMapToFallbackLocation();
                    }
                })
                .addOnFailureListener(e -> {
                    if (isFinishing() || isDestroyed()) return;
                    moveMapToFallbackLocation();
                });
    }

    private void moveMapToLocation(LatLng latLng) {
        if (googleMap == null || !isValidCoordinates(latLng.latitude, latLng.longitude)) return;
        googleMap.animateCamera(CameraUpdateFactory.newLatLngZoom(latLng, MAP_ZOOM));
    }

    private void moveMapToFallbackLocation() {
        moveMapToLocation(new LatLng(FALLBACK_LAT, FALLBACK_LNG));
    }

    private boolean isValidCoordinates(double lat, double lng) {
        return lat >= -90.0 && lat <= 90.0 && lng >= -180.0 && lng <= 180.0;
    }

    private void fetchAddressFromCoordinates(double lat, double lng) {
        if (isFinishing() || isDestroyed()) return;
        try {
            executorService.execute(() -> {
                Geocoder geocoder = new Geocoder(AddEditAddressActivity.this, Locale.getDefault());
                try {
                    List<android.location.Address> addresses = geocoder.getFromLocation(lat, lng, 1);
                    if (addresses != null && !addresses.isEmpty()) {
                        android.location.Address addr = addresses.get(0);
                        handler.post(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            isUpdatingMapAddress = true;
                            if (addr.getThoroughfare() != null) roadAreaEditText.setText(addr.getThoroughfare());
                            else if (addr.getSubLocality() != null) roadAreaEditText.setText(addr.getSubLocality());
                            if (addr.getLocality() != null) cityEditText.setText(addr.getLocality());
                            if (addr.getAdminArea() != null) stateEditText.setText(addr.getAdminArea());
                            if (addr.getPostalCode() != null) pincodeEditText.setText(addr.getPostalCode());
                            setSelectedAddress(addr.getAddressLine(0));
                            isUpdatingMapAddress = false;
                        });
                    }
                } catch (IOException e) {
                    Log.w(TAG, "Geocoder failed", e);
                }
            });
        } catch (RejectedExecutionException ignored) {}
    }

    private void setSelectedAddress(String address) {
        if (tvSelectedAddress != null) tvSelectedAddress.setText(address != null ? address : "");
    }

    private void dismissAllPopups() {
        dismissPopup(statePopup);
        dismissPopup(cityPopup);
        dismissPopup(streetPopup);
    }

    private void dismissPopup(ListPopupWindow popup) {
        if (popup != null && popup.isShowing()) popup.dismiss();
    }

    @Override
    protected void onDestroy() {
        dismissAllPopups();
        if (searchRunnable != null) handler.removeCallbacks(searchRunnable);
        if (locationCancellationSource != null) locationCancellationSource.cancel();
        if (executorService != null) executorService.shutdownNow();
        super.onDestroy();
    }
}

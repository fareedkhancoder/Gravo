package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import com.bumptech.glide.Glide;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.gravo.Meher.ui.viewmodels.ProfileSetupViewModel;
import com.gravo.Meher.utils.CustomerEntryRouter;

public class ProfileSetupActivity extends AppCompatActivity {
    private static final String STATE_IMAGE_URI = "profile_image_uri";
    private ProfileSetupViewModel viewModel;
    private TextInputEditText nameInput;
    private TextInputLayout nameLayout;
    private MaterialButton continueButton;
    private ProgressBar progress;
    private TextView errorView;
    private ShapeableImageView avatar;
    private Uri imageUri;
    private ActivityResultLauncher<PickVisualMediaRequest> imagePicker;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_profile_setup);
        viewModel = new ViewModelProvider(this).get(ProfileSetupViewModel.class);
        nameInput = findViewById(R.id.fullNameInput);
        nameLayout = findViewById(R.id.fullNameLayout);
        continueButton = findViewById(R.id.continueButton);
        progress = findViewById(R.id.profileProgress);
        errorView = findViewById(R.id.profileError);
        avatar = findViewById(R.id.profileAvatar);

        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) {
            CustomerEntryRouter.restart(this);
            return;
        }
        if (state != null && state.containsKey(STATE_IMAGE_URI)) {
            String savedUri = state.getString(STATE_IMAGE_URI);
            if (savedUri != null) imageUri = Uri.parse(savedUri);
        }
        if (imageUri != null) Glide.with(this).load(imageUri).circleCrop().into(avatar);
        String existingName = user.getDisplayName();
        if (existingName != null && (nameInput.getText() == null
                || nameInput.getText().toString().trim().isEmpty())) nameInput.setText(existingName);

        imagePicker = registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
            if (uri != null) {
                imageUri = uri;
                try {
                    getContentResolver().takePersistableUriPermission(uri,
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (SecurityException ignored) { }
                Glide.with(this).load(uri).circleCrop().into(avatar);
            }
        });
        findViewById(R.id.chooseProfilePicture).setOnClickListener(v -> imagePicker.launch(
                new PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                        .build()));
        continueButton.setOnClickListener(v -> saveProfile());
        viewModel.getSaving().observe(this, this::setSaving);
        viewModel.getError().observe(this, error -> {
            if (error != null && !error.trim().isEmpty()) showError(error);
        });
        viewModel.getSaved().observe(this, saved -> {
            if (Boolean.TRUE.equals(saved) && !isFinishing() && !isDestroyed())
                CustomerEntryRouter.restartForHome(this,
                        getIntent().getBooleanExtra("ENTRY_OPEN_CART", false));
        });
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        if (imageUri != null) outState.putString(STATE_IMAGE_URI, imageUri.toString());
        super.onSaveInstanceState(outState);
    }

    private void saveProfile() {
        if (Boolean.TRUE.equals(viewModel.getSaving().getValue())) return;
        String fullName = nameInput.getText() == null ? "" : nameInput.getText().toString().trim();
        nameLayout.setError(null);
        if (fullName.isEmpty()) {
            nameLayout.setError("Enter your full name");
            nameInput.requestFocus();
            return;
        }
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) {
            showError("Your session ended. Please sign in again.");
            return;
        }
        viewModel.save(user, fullName, imageUri);
    }

    private void setSaving(boolean value) {
        continueButton.setEnabled(!value);
        findViewById(R.id.chooseProfilePicture).setEnabled(!value);
        progress.setVisibility(value ? View.VISIBLE : View.GONE);
        errorView.setVisibility(View.GONE);
    }

    private void showError(String message) {
        errorView.setText(message);
        errorView.setVisibility(View.VISIBLE);
    }
}

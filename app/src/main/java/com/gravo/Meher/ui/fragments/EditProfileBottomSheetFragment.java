package com.gravo.Meher.ui.fragments;

import com.gravo.Meher.R;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.gravo.Meher.data.repository.AccountRepository;

public class EditProfileBottomSheetFragment extends BottomSheetDialogFragment {

    public interface OnProfileUpdatedListener {
        void onProfileUpdated();
    }

    private AccountRepository repository;
    private OnProfileUpdatedListener listener;

    private ImageView ivAvatar;
    private TextView btnChangePhoto;
    private EditText etName;
    private EditText etPhone;
    private MaterialButton btnSave;
    private ProgressBar progressBar;

    private Uri selectedImageUri;
    private ActivityResultLauncher<PickVisualMediaRequest> photoPickerLauncher;

    public void setOnProfileUpdatedListener(OnProfileUpdatedListener listener) {
        this.listener = listener;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        photoPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.PickVisualMedia(),
                uri -> {
                    if (uri != null) {
                        selectedImageUri = uri;
                        Glide.with(requireContext()).load(uri).into(ivAvatar);
                    }
                }
        );
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.bottom_sheet_edit_profile, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        repository = new AccountRepository(requireContext());

        ivAvatar = view.findViewById(R.id.ivEditAvatar);
        btnChangePhoto = view.findViewById(R.id.btnChangePhoto);
        etName = view.findViewById(R.id.etEditName);
        etPhone = view.findViewById(R.id.etEditPhone);
        btnSave = view.findViewById(R.id.btnSaveProfile);
        progressBar = view.findViewById(R.id.pbEditProfile);

        View.OnClickListener pickPhotoListener = v -> photoPickerLauncher.launch(
                new PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                        .build()
        );

        ivAvatar.setOnClickListener(pickPhotoListener);
        btnChangePhoto.setOnClickListener(pickPhotoListener);

        loadCurrentProfile();

        btnSave.setOnClickListener(v -> saveProfile());
    }

    private void loadCurrentProfile() {
        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        if (currentUser == null) return;

        repository.getUserProfile(currentUser.getUid(), new AccountRepository.UserProfileCallback() {
            @Override
            public void onSuccess(AccountRepository.UserProfile profile) {
                if (!isAdded()) return;
                if (profile.name != null) etName.setText(profile.name);
                if (profile.phone != null) etPhone.setText(profile.phone);
                if (profile.avatarUrl != null && !profile.avatarUrl.trim().isEmpty()) {
                    Glide.with(requireContext())
                            .load(profile.avatarUrl)
                            .placeholder(R.drawable.ic_account)
                            .into(ivAvatar);
                }
            }

            @Override
            public void onFailure(Exception error) {
                // Non-blocking
            }
        });
    }

    private void saveProfile() {
        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        if (currentUser == null) return;

        String name = etName.getText().toString().trim();
        String phone = etPhone.getText().toString().trim();

        if (name.isEmpty()) {
            etName.setError("Name is required");
            return;
        }

        setLoading(true);

        repository.updateUserProfile(
                currentUser.getUid(), name, phone, selectedImageUri,
                progressPct -> {
                    if (progressBar != null) progressBar.setProgress(progressPct);
                },
                new AccountRepository.ActionCallback() {
                    @Override
                    public void onSuccess() {
                        if (!isAdded()) return;
                        Toast.makeText(requireContext(), "Profile updated!", Toast.LENGTH_SHORT).show();
                        if (listener != null) listener.onProfileUpdated();
                        dismiss();
                    }

                    @Override
                    public void onFailure(Exception error) {
                        if (!isAdded()) return;
                        setLoading(false);
                        Toast.makeText(requireContext(), "Failed to update profile: " + error.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }
        );
    }

    private void setLoading(boolean loading) {
        if (progressBar != null) progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (btnSave != null) btnSave.setEnabled(!loading);
        if (etName != null) etName.setEnabled(!loading);
        if (etPhone != null) etPhone.setEnabled(!loading);
        if (btnChangePhoto != null) btnChangePhoto.setEnabled(!loading);
    }
}

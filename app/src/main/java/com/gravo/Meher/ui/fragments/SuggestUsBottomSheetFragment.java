package com.gravo.Meher.ui.fragments;

import com.gravo.Meher.R;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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

public class SuggestUsBottomSheetFragment extends BottomSheetDialogFragment {

    private AccountRepository repository;

    private EditText etSubject;
    private EditText etMessage;
    private FrameLayout attachmentContainer;
    private ImageView ivAttachmentPreview;
    private ImageView btnRemoveAttachment;
    private LinearLayout btnAddPhotoAttachment;
    private MaterialButton btnSubmit;
    private ProgressBar progressBar;

    private Uri attachmentUri;
    private ActivityResultLauncher<PickVisualMediaRequest> photoPickerLauncher;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        photoPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.PickVisualMedia(),
                uri -> {
                    if (uri != null) {
                        attachmentUri = uri;
                        if (attachmentContainer != null) attachmentContainer.setVisibility(View.VISIBLE);
                        if (ivAttachmentPreview != null) {
                            Glide.with(requireContext()).load(uri).into(ivAttachmentPreview);
                        }
                    }
                }
        );
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.bottom_sheet_suggest_us, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        repository = new AccountRepository(requireContext());

        etSubject = view.findViewById(R.id.etSuggestSubject);
        etMessage = view.findViewById(R.id.etSuggestMessage);
        attachmentContainer = view.findViewById(R.id.attachmentContainer);
        ivAttachmentPreview = view.findViewById(R.id.ivSuggestAttachmentPreview);
        btnRemoveAttachment = view.findViewById(R.id.btnRemoveAttachment);
        btnAddPhotoAttachment = view.findViewById(R.id.btnAddPhotoAttachment);
        btnSubmit = view.findViewById(R.id.btnSubmitSuggest);
        progressBar = view.findViewById(R.id.pbSuggestUs);

        btnAddPhotoAttachment.setOnClickListener(v -> photoPickerLauncher.launch(
                new PickVisualMediaRequest.Builder()
                        .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                        .build()
        ));

        btnRemoveAttachment.setOnClickListener(v -> {
            attachmentUri = null;
            if (attachmentContainer != null) attachmentContainer.setVisibility(View.GONE);
        });

        btnSubmit.setOnClickListener(v -> submitSuggestion());
    }

    private void submitSuggestion() {
        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        if (currentUser == null) {
            Toast.makeText(requireContext(), "Please log in to submit suggestions.", Toast.LENGTH_SHORT).show();
            return;
        }

        String subject = etSubject.getText().toString().trim();
        String message = etMessage.getText().toString().trim();

        if (message.isEmpty()) {
            etMessage.setError("Please write your suggestion");
            return;
        }

        setLoading(true);

        repository.submitFeedback(
                currentUser.getUid(), subject, message, attachmentUri,
                pct -> {
                    if (progressBar != null) progressBar.setProgress(pct);
                },
                new AccountRepository.ActionCallback() {
                    @Override
                    public void onSuccess() {
                        if (!isAdded()) return;
                        Toast.makeText(requireContext(), "Thank you for your suggestion!", Toast.LENGTH_LONG).show();
                        dismiss();
                    }

                    @Override
                    public void onFailure(Exception error) {
                        if (!isAdded()) return;
                        setLoading(false);
                        Toast.makeText(requireContext(), "Failed to submit: " + error.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }
        );
    }

    private void setLoading(boolean loading) {
        if (progressBar != null) progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (btnSubmit != null) btnSubmit.setEnabled(!loading);
        if (etSubject != null) etSubject.setEnabled(!loading);
        if (etMessage != null) etMessage.setEnabled(!loading);
        if (btnAddPhotoAttachment != null) btnAddPhotoAttachment.setEnabled(!loading);
        if (btnRemoveAttachment != null) btnRemoveAttachment.setEnabled(!loading);
    }
}

package com.iriun.webcam;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;
import androidx.preference.PreferenceViewHolder;

import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.jacksoftw.webcam.R;

public class PasscodePreference extends Preference {

    private final Context context;
    private String passcode;

    public PasscodePreference(Context context, AttributeSet attributeSet) {
        super(context, attributeSet);
        this.context = context;
    }

    @Override
    public void onBindViewHolder(@NonNull PreferenceViewHolder holder) {
        super.onBindViewHolder(holder);
        TextInputLayout textInputLayout = (TextInputLayout) holder.findViewById(R.id.passcodeLayout);
        TextInputEditText textInputEditText = (TextInputEditText) holder.findViewById(R.id.passcodeEdit);
        if (textInputLayout == null || textInputEditText == null) {
            return;
        }

        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context);
        passcode = sharedPreferences.getString("prefPasscode", "");

        if (MainActivity.isProVersion) {
            textInputLayout.setHint(passcode.isEmpty() ? R.string.passcode_not_set : R.string.passcode);
            textInputEditText.setText(passcode);
            textInputLayout.setEnabled(true);
        } else {
            textInputLayout.setHint(R.string.passcode_pro_requirement);
            textInputLayout.setEnabled(false);
        }

        textInputEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable editable) {
                passcode = editable.toString().trim();
                sharedPreferences.edit().putString("prefPasscode", passcode).apply();
            }
        });

        textInputEditText.setOnEditorActionListener((textView, actionId, keyEvent) -> {
            if (actionId != EditorInfo.IME_ACTION_DONE) {
                return false;
            }
            textInputLayout.setHint(textInputEditText.length() > 0 ? R.string.passcode : R.string.passcode_not_set);
            textInputEditText.clearFocus();
            return false;
        });
    }
}

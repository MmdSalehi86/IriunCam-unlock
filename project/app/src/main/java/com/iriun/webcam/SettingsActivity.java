package com.iriun.webcam;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;
import androidx.preference.SeekBarPreference;
import androidx.preference.SwitchPreference;

import com.jacksoftw.webcam.R;

import java.util.ArrayList;
import java.util.List;

public class SettingsActivity extends AppCompatActivity {

    public static class SettingsFragment extends PreferenceFragmentCompat
            implements SharedPreferences.OnSharedPreferenceChangeListener {

        private ListPreference orientationPref;
        private ListPreference cameraIdxPref;
        private SeekBarPreference micBoostPref;
        private SharedPreferences sharedPreferences;
        private PasscodePreference passcodePref;
        private SwitchPreference gridPref;

        @Override
        public void onCreatePreferences(@Nullable Bundle savedInstanceState, @Nullable String rootKey) {
            setPreferencesFromResource(R.xml.preferences, rootKey);
            orientationPref = findPreference("prefOrientation");
            cameraIdxPref = findPreference("prefCameraIdx");
            micBoostPref = findPreference("prefMicBoost");
            if (micBoostPref != null) {
                micBoostPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    int val = (newValue instanceof Integer) ? (Integer) newValue : 0;
                    if (val < 1) {
                        preference.setSummary("Automatic");
                    } else {
                        preference.setSummary("+" + val + "dB");
                    }
                    return true;
                });
            }
            passcodePref = findPreference("prefPasscodeKey");
            gridPref = findPreference("prefGrid");
        }

        @Override
        public void onCreate(@Nullable Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            sharedPreferences = getPreferenceManager().getSharedPreferences();
            Preference proStatus = findPreference("prefProStatus");
            if (proStatus != null) {
                proStatus.setTitle(requireContext().getString(R.string.app_name) + " v2.9.7");
                if (MainActivity.isTrialVersion) {
                    proStatus.setSummary("Trial version in use");
                } else if (MainActivity.isProVersion) {
                    proStatus.setSummary(requireContext().getString(R.string.prefProVersion));
                } else {
                    proStatus.setSummary(requireContext().getString(R.string.prefFreeVersion));
                }
            }
        }

        @Override
        public void onResume() {
            super.onResume();
            View view = getView();
            if (view != null) {
                view.setFitsSystemWindows(true);
            }
            if (orientationPref != null && orientationPref.getEntry() != null) {
                orientationPref.setSummary(orientationPref.getEntry().toString());
            }

            Context ctx = requireContext();
            List<CameraInfo> cameras = new ArrayList<>();
            String rawList = PreferenceManager.getDefaultSharedPreferences(ctx)
                    .getString("cameraList", "-1,-1,No camera");
            for (String entry : rawList.split("/")) {
                String[] parts = entry.split(",");
                if (parts.length >= 3) {
                    cameras.add(new CameraInfo(parts[0], parts[1], parts[2]));
                }
            }
            CharSequence[] entryValues = new CharSequence[cameras.size()];
            CharSequence[] entries = new CharSequence[cameras.size()];
            for (int i = 0; i < cameras.size(); i++) {
                entryValues[i] = Integer.toString(i);
                entries[i] = cameras.get(i).name;
            }
            if (cameraIdxPref != null) {
                cameraIdxPref.setEntryValues(entryValues);
                cameraIdxPref.setEntries(entries);
                if (cameraIdxPref.getEntry() != null) {
                    cameraIdxPref.setSummary(cameraIdxPref.getEntry().toString());
                }
            }

            if (micBoostPref != null && sharedPreferences != null) {
                double gain = sharedPreferences.getInt("prefGain", 0) / 1024.0;
                if (gain < 1.0) {
                    micBoostPref.setValue(0);
                    micBoostPref.setSummary("Automatic");
                } else {
                    int db = Math.min(Math.round((float) Math.log10(gain) * 20.0f), 20);
                    micBoostPref.setValue(db);
                    micBoostPref.setSummary("+" + db + "dB");
                }
            }

            if (passcodePref != null) {
                passcodePref.setEnabled(MainActivity.isProVersion);
            }
            if (gridPref != null) {
                gridPref.setEnabled(MainActivity.isProVersion);
                gridPref.setSummary(MainActivity.isProVersion ? "" : "Available in Pro version");
                if (!MainActivity.isProVersion) {
                    gridPref.setChecked(false);
                }
            }

            if (sharedPreferences != null) {
                sharedPreferences.registerOnSharedPreferenceChangeListener(this);
            }
        }

        @Override
        public void onPause() {
            if (sharedPreferences != null) {
                sharedPreferences.unregisterOnSharedPreferenceChangeListener(this);
                if (micBoostPref != null) {
                    int val = micBoostPref.getValue();
                    if (val < 1) {
                        sharedPreferences.edit().putInt("prefGain", 0).apply();
                    } else {
                        int gain = (int) (Math.pow(10.0, val / 20.0) * 1024.0);
                        sharedPreferences.edit().putInt("prefGain", gain).apply();
                    }
                }
            }
            super.onPause();
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, @Nullable String key) {
            if (orientationPref != null && orientationPref.getEntry() != null) {
                orientationPref.setSummary(orientationPref.getEntry().toString());
            }
            if (cameraIdxPref != null && cameraIdxPref.getEntry() != null) {
                cameraIdxPref.setSummary(cameraIdxPref.getEntry().toString());
            }
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(android.R.id.content, new SettingsFragment())
                    .commit();
        }
    }
}

package com.akylas.enforcedoze;

import static com.akylas.enforcedoze.Utils.logToLogcat;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.app.TimePickerDialog;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;
import androidx.core.app.ActivityCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.DialogFragment;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceManager;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;
import androidx.recyclerview.widget.RecyclerView;

import android.util.Log;
import android.view.MenuItem;
import android.view.View;
import android.widget.Toast;

import com.afollestad.materialdialogs.MaterialDialog;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.jakewharton.processphoenix.ProcessPhoenix;
import com.nanotasks.Completion;
import com.nanotasks.Tasks;

import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import eu.chainfire.libsuperuser.Shell;

public class SettingsActivity extends AppCompatActivity implements PreferenceFragmentCompat.OnPreferenceStartScreenCallback {
    public static String TAG = "EnforceDoze";
    static MaterialDialog progressDialog1 = null;
    private static Shell.Interactive rootSession;
    private static Shell.Interactive nonRootSession;

    private static void log(String message) {
            logToLogcat(TAG, message);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_settings);
        if (savedInstanceState == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.settings, new SettingsFragment())
                    .commit();
        }
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        getSupportActionBar().setDisplayHomeAsUpEnabled(true);

    }

    @Override
    public boolean onPreferenceStartScreen(PreferenceFragmentCompat caller, PreferenceScreen pref) {
        SettingsFragment fragment = SettingsFragment.newInstance(pref.getKey());
        getSupportFragmentManager()
                .beginTransaction()
                .setCustomAnimations(R.anim.settings_enter, R.anim.settings_exit, R.anim.settings_pop_enter, R.anim.settings_pop_exit)
                .replace(R.id.settings, fragment)
                .addToBackStack(pref.getKey())
                .commit();
        return true;
    }

    public static void reloadSettings(Context context) {
        if (Utils.isMyServiceRunning(ForceDozeService.class, context)) {
            Intent intent = new Intent("reload-settings");
            LocalBroadcastManager.getInstance(context).sendBroadcast(intent);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (rootSession != null) {
            if (rootSession.isRunning()) {
                rootSession.close();
            }
            rootSession = null;
        }
        if (nonRootSession != null) {
            nonRootSession.close();
            nonRootSession = null;
        }
        reloadSettings(this);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        switch (id) {
            case android.R.id.home:
                if (getSupportFragmentManager().getBackStackEntryCount() > 0) {
                    getSupportFragmentManager().popBackStack();
                } else {
                    onBackPressed();
                }
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public static class SettingsFragment extends PreferenceFragmentCompat implements SharedPreferences.OnSharedPreferenceChangeListener {

        // static like rootSession: sub-screens are new fragments but reuse the already opened root shell,
        // which never reports back, so an instance field would stay false there
        static boolean isSuAvailable = false;
        boolean isShizukuAvailable = false;
        // last known root/shizuku state, shared so each new sub-screen starts with the right enabled state
        private static Boolean cachedRootEnabled = null;
        private ShizukuHandler shizukuHandler;

        private final ActivityResultLauncher<String> backupLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument(SettingsBackup.MIME_TYPE), uri -> {
                    if (uri != null) {
                        backupSettings(uri);
                    }
                });
        private final ActivityResultLauncher<String[]> restoreLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), uri -> {
                    if (uri != null) {
                        confirmRestoreSettings(uri);
                    }
                });

        public static SettingsFragment newInstance(String rootKey) {
            SettingsFragment fragment = new SettingsFragment();
            Bundle args = new Bundle();
            args.putString(ARG_PREFERENCE_ROOT, rootKey);
            fragment.setArguments(args);
            return fragment;
        }

        private static android.graphics.drawable.Drawable tintedIcon(android.graphics.drawable.Drawable icon, int tint) {
            android.graphics.drawable.Drawable wrapped = DrawableCompat.wrap(icon.mutate());
            DrawableCompat.setTint(wrapped, tint);
            return wrapped;
        }

        private void removeIconSpace(PreferenceGroup group) {
            for (int i = 0; i < group.getPreferenceCount(); i++) {
                Preference pref = group.getPreference(i);
                pref.setIconSpaceReserved(false);
                // the sub-screen icons are plain white/black vectors; tint them to the theme
                // (the colored sponsor heart keeps its own color)
                if (pref.getIcon() != null && !"sponsorProject".equals(pref.getKey())) {
                    int tint = MaterialColors.getColor(requireContext(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0);
                    pref.setIcon(tintedIcon(pref.getIcon(), tint));
                }

                if (pref instanceof PreferenceGroup) {
                    removeIconSpace((PreferenceGroup) pref);
                }
            }
        }
        @Override
        public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            // opaque so a sliding screen fully covers the one underneath
            view.setBackgroundColor(MaterialColors.getColor(view, android.R.attr.colorBackground));

            ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
                RecyclerView recyclerView =
                        v.findViewById(androidx.preference.R.id.recycler_view);

                if (recyclerView != null) {
                    int bottomInset = insets
                            .getInsets(WindowInsetsCompat.Type.systemBars())
                            .bottom;

                    recyclerView.setPadding(
                            recyclerView.getPaddingLeft(),
                            recyclerView.getPaddingTop(),
                            recyclerView.getPaddingRight(),
                            bottomInset
                    );
                    recyclerView.setClipToPadding(false);
                }
                return insets;
            });
        }
        @Override
        public void onDisplayPreferenceDialog(@NonNull androidx.preference.Preference preference) {
            if (preference instanceof ListPreference) {
                showListPreferenceDialog((ListPreference)preference);
            } else {
                super.onDisplayPreferenceDialog(preference);
            }
        }

        private void showListPreferenceDialog(ListPreference preference) {
            DialogFragment dialogFragment = new MaterialListPreference();
            Bundle bundle = new Bundle(1);
            bundle.putString("key", preference.getKey());
            dialogFragment.setArguments(bundle);
            dialogFragment.setTargetFragment(this, 0);
            dialogFragment.show(getParentFragmentManager(), "androidx.preference.PreferenceFragment.DIALOG");
        }

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
        }

        // the root screen shows live state instead of static descriptions
        private void updateRootSummaries() {
            if (getPreferenceScreen() == null || getArguments() != null && getArguments().getString(ARG_PREFERENCE_ROOT) != null) {
                return;
            }
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());

            Preference general = findPreference("generalSettings");
            ListPreference mode = findPreference("executionMode");
            if (general != null && mode != null && mode.getEntry() != null) {
                general.setSummary(getString(R.string.settings_summary_execution_mode, mode.getEntry()));
            }

            Preference scheduling = findPreference("schedulingSettings");
            if (scheduling != null) {
                java.util.List<String> parts = new ArrayList<>();
                int delay = prefs.getInt("dozeEnterDelay", 0);
                if (delay > 0) {
                    String value = delay % 60 == 0 ? getString(R.string.stats_duration_minutes, delay / 60)
                            : delay < 60 ? getString(R.string.duration_seconds_short, delay)
                            : getString(R.string.stats_duration_minutes, delay / 60) + " " + getString(R.string.duration_seconds_short, delay % 60);
                    parts.add(getString(R.string.settings_summary_delay, value));
                }
                int periods = getSortedCustomDozePeriods(prefs).size();
                if (periods > 0) {
                    parts.add(getString(R.string.settings_summary_periods, periods));
                }
                scheduling.setSummary(parts.isEmpty() ? getString(R.string.settings_scheduling_summary) : android.text.TextUtils.join(" · ", parts));
            }
        }

        @Override
        public void onResume() {
            super.onResume();
            updateRootSummaries();
            // title lives with the visible screen so it survives rotation and back navigation
            AppCompatActivity activity = (AppCompatActivity) getActivity();
            if (activity != null && activity.getSupportActionBar() != null) {
                CharSequence title = getPreferenceScreen() != null ? getPreferenceScreen().getTitle() : null;
                if (title != null) {
                    activity.getSupportActionBar().setTitle(title);
                } else {
                    activity.getSupportActionBar().setTitle(R.string.settings_menu_item);
                }
            }
        }

        private void initializeShizuku() {
            shizukuHandler.checkShizukuAvailability();
            shizukuHandler.setOnAvailibilityChangeListener(value -> {
                isShizukuAvailable = value;
                toggleRootFeatures(isShizukuAvailable || isSuAvailable);
            });
            isShizukuAvailable = shizukuHandler.isShizukuAvailable();
            log("Shizuku mode enabled, available: " + isShizukuAvailable);
        }


        @Override
        public void onCreatePreferences(@Nullable Bundle savedInstanceState, String rootKey) {
            shizukuHandler = ShizukuHandler.getInstance(getActivity());
            boolean useShizuku = Utils.isShizukuMode(getActivity());
            isShizukuAvailable = false;
            if (useShizuku) {
                initializeShizuku();
            }
            // Initialize root and non-root shell
            executeCommandWithRoot("whoami");
            executeCommandWithoutRoot("whoami");

            setPreferencesFromResource(R.xml.prefs, rootKey);
            removeIconSpace(getPreferenceScreen());

            SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(getActivity());
            sharedPreferences.registerOnSharedPreferenceChangeListener(this);

            // --- Sponsor preference (root screen only) ---
            Preference sponsorPref = findPreference("sponsorProject");
            if (sponsorPref != null) {
                sponsorPref.setOnPreferenceClickListener(preference -> {
                    Utils.openUrl(getActivity(), "https://github.com/sponsors/farfromrefug");
                    return true;
                });
            }

            // --- General sub-screen preferences ---
            Preference showPersistentNotif = findPreference("showPersistentNotif");
            if (showPersistentNotif != null) {
                showPersistentNotif.setOnPreferenceChangeListener((preference, value) -> {
                    if ((boolean) value) {
                        if (!Utils.isPostNotificationPermissionGranted(getActivity())) {
                            requestNotificationPermission();
                            return false;
                        }
                    }
                    return true;
                });
            }

            final Preference executionMode = findPreference("executionMode");
            if (executionMode != null) {
                executionMode.setOnPreferenceChangeListener((preference, value) -> {
                    if (value.equals("shizuku")) {
                        initializeShizuku();
                        ShizukuHandler.getInstance(getActivity()).requestShizukuPermission();
                        Utils.grantPermissionsViaShizuku(getActivity());
                        toggleRootFeatures(isSuAvailable || isShizukuAvailable);
                    } else {
                        toggleRootFeatures(isSuAvailable);
                    }
                    boolean serviceEnabled = sharedPreferences.getBoolean("serviceEnabled", false);
                    if (serviceEnabled) {
                        Context context = getActivity();
                        Intent intent = new Intent(context, ForceDozeService.class);
                        context.stopService(intent);
                        context.startService(intent);
                    }
                    return true;
                });
            }

            SwitchPreferenceCompat autoRotateFixPref = findPreference("autoRotateAndBrightnessFix");
            if (autoRotateFixPref != null) {
                autoRotateFixPref.setOnPreferenceChangeListener((preference, o) -> {
                    if (!Utils.isWriteSettingsPermissionGranted(getActivity())) {
                        requestWriteSettingsPermission();
                        return false;
                    } else return true;
                });
            }

            // --- Doze Enhancements sub-screen preferences ---
            Preference turnOffDataInDoze = findPreference("turnOffDataInDoze");
            Preference dozeNotificationBlocklist = findPreference("blacklistAppNotifications");
            Preference dozeAppBlocklist = findPreference("blacklistApps");
            Preference turnOffBluetoothInDoze = findPreference("turnOffBluetoothInDoze");
            Preference turnOffGPSInDoze = findPreference("turnOffGPSInDoze");

            if (turnOffDataInDoze != null) {
                turnOffDataInDoze.setEnabled(false);
                turnOffDataInDoze.setOnPreferenceChangeListener((preference, o) -> {
                    final boolean newValue = (boolean) o;
                    if (!newValue) {
                        return true;
                    } else {
                        if (isSuAvailable) {
                            log("Phone is rooted and SU permission granted");
                            log("Granting android.permission.READ_PHONE_STATE to com.akylas.enforcedoze");
                            executeCommand("pm grant com.akylas.enforcedoze android.permission.READ_PHONE_STATE");
                            return true;
                        } else {
                            log("SU permission denied or not available");
                            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(getActivity());
                            builder.setTitle(getString(R.string.error_text));
                            builder.setMessage(getString(R.string.su_perm_denied_msg));
                            builder.setPositiveButton(getString(R.string.close_button_text), (dialogInterface, i) -> dialogInterface.dismiss());
                            builder.show();
                            return false;
                        }
                    }
                });
            }
            if (dozeNotificationBlocklist != null) {
                dozeNotificationBlocklist.setEnabled(false);
            }
            if (dozeAppBlocklist != null) {
                dozeAppBlocklist.setEnabled(false);
            }
            if (turnOffBluetoothInDoze != null) {
                turnOffBluetoothInDoze.setEnabled(false);
            }
            if (turnOffGPSInDoze != null) {
                turnOffGPSInDoze.setEnabled(false);
            }

            Preference whitelistMusicAppNetwork = findPreference("whitelistMusicAppNetwork");
            if (whitelistMusicAppNetwork != null) {
                whitelistMusicAppNetwork.setOnPreferenceChangeListener((preference, o) -> {
                    final boolean newValue = (boolean) o;
                    if (newValue) {
                        Boolean hasPermission = NotificationService.Companion.getInstance() != null;
                        if (!hasPermission) {
                            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(getActivity());
                            builder.setTitle(getString(R.string.notifications_permission));
                            builder.setMessage(getString(R.string.notifications_permission_explanation));
                            builder.setPositiveButton(getString(R.string.open_button_text), (dialogInterface, i) -> {
                                Intent settingsIntent = null;
                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                    settingsIntent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            .putExtra(Settings.EXTRA_APP_PACKAGE, getActivity().getPackageName());
                                }
                                getActivity().startActivity(settingsIntent);
                                dialogInterface.dismiss();
                            });
                            builder.show();
                        }
                    }
                    return true;
                });
            }

            Preference whitelistCurrentApp = findPreference("whitelistCurrentApp");
            if (whitelistCurrentApp != null) {
                whitelistCurrentApp.setOnPreferenceChangeListener((preference, o) -> {
                    final boolean newValue = (boolean) o;
                    if (newValue) {
                        if (!isSuAvailable && !Utils.isUsageStatsPermissionGranted(getContext())) {
                            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(getActivity());
                            builder.setTitle(getString(R.string.usage_access_permission));
                            builder.setMessage(getString(R.string.usage_access_explanation));
                            builder.setPositiveButton(getString(R.string.open_button_text), (dialogInterface, i) -> {
                                Intent usageIntent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    // jump straight to this app's entry
                                    usageIntent.setData(Uri.parse("package:" + getActivity().getPackageName()));
                                }
                                try {
                                    getActivity().startActivity(usageIntent);
                                } catch (Exception e) {
                                    // some OEM builds reject the per-app form, fall back to the list
                                    getActivity().startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                                }
                                dialogInterface.dismiss();
                            });
                            builder.show();
                        }
                    }
                    return true;
                });
            }

            if (cachedRootEnabled != null) {
                toggleRootFeatures(cachedRootEnabled);
            }

            // --- Scheduling sub-screen preferences ---
            Preference dozeDelay = findPreference("dozeEnterDelay");
            if (dozeDelay != null) {
                dozeDelay.setOnPreferenceChangeListener((preference, o) -> {
                    int delay = (int) o;
                    if (delay >= 5 * 60) {
                        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(getActivity());
                        builder.setTitle(getString(R.string.doze_delay_warning_dialog_title));
                        builder.setMessage(getString(R.string.doze_delay_warning_dialog_text));
                        builder.setPositiveButton(getString(R.string.okay_button_text), (dialogInterface, i) -> dialogInterface.dismiss());
                        builder.show();
                    }
                    return true;
                });
            }

            Preference customDozePeriods = findPreference("customDozePeriods");
            if (customDozePeriods != null) {
                updateCustomDozePeriodsSummary(customDozePeriods, sharedPreferences);
                customDozePeriods.setOnPreferenceClickListener(preference -> {
                    showCustomDozePeriodsDialog(sharedPreferences, customDozePeriods);
                    return true;
                });
            }

            // --- Advanced sub-screen preferences ---
            Preference backupSettingsPref = findPreference("backupSettings");
            if (backupSettingsPref != null) {
                backupSettingsPref.setOnPreferenceClickListener(preference -> {
                    backupLauncher.launch(SettingsBackup.DEFAULT_FILE_NAME);
                    return true;
                });
            }
            Preference restoreSettingsPref = findPreference("restoreSettings");
            if (restoreSettingsPref != null) {
                restoreSettingsPref.setOnPreferenceClickListener(preference -> {
                    restoreLauncher.launch(new String[]{SettingsBackup.MIME_TYPE, "text/plain", "application/octet-stream"});
                    return true;
                });
            }

            Preference resetForceDozePref = findPreference("resetForceDoze");
            if (resetForceDozePref != null) {
                resetForceDozePref.setOnPreferenceClickListener(preference -> {
                    MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(getActivity());
                    builder.setTitle(getString(R.string.forcedoze_reset_initial_dialog_title));
                    builder.setMessage(getString(R.string.forcedoze_reset_initial_dialog_text));
                    builder.setPositiveButton(getString(R.string.yes_button_text), (dialogInterface, i) -> {
                        dialogInterface.dismiss();
                        resetForceDoze();
                    });
                    builder.setNegativeButton(getString(R.string.no_button_text), (dialogInterface, i) -> dialogInterface.dismiss());
                    builder.show();
                    return true;
                });
            }

            Preference clearDozeStats = findPreference("resetDozeStats");
            if (clearDozeStats != null) {
                clearDozeStats.setOnPreferenceClickListener(preference -> {
                    progressDialog1 = new MaterialDialog.Builder(getActivity())
                            .title(getString(R.string.please_wait_text))
                            .cancelable(false)
                            .autoDismiss(false)
                            .content(getString(R.string.clearing_doze_stats_text))
                            .progress(true, 0)
                            .show();
                    Tasks.executeInBackground(getActivity(), () -> {
                        log("Clearing Doze stats");
                        SharedPreferences sharedPreferences13 = PreferenceManager.getDefaultSharedPreferences(getContext());
                        SharedPreferences.Editor editor = sharedPreferences13.edit();
                        editor.remove("dozeUsageDataAdvanced");
                        return editor.commit();
                    }, new Completion<Boolean>() {
                        @Override
                        public void onSuccess(Context context, Boolean result) {
                            if (progressDialog1 != null) {
                                progressDialog1.dismiss();
                            }
                            if (result) {
                                log("Doze stats successfully cleared");
                                if (Utils.isMyServiceRunning(ForceDozeService.class, context)) {
                                    Intent intent = new Intent("reload-settings");
                                    LocalBroadcastManager.getInstance(context).sendBroadcast(intent);
                                }
                                MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context);
                                builder.setTitle(getString(R.string.cleared_text));
                                builder.setMessage(getString(R.string.doze_battery_stats_clear_msg));
                                builder.setPositiveButton(getString(R.string.close_button_text), (dialogInterface, i) -> dialogInterface.dismiss());
                                builder.show();
                            }
                        }

                        @Override
                        public void onError(Context context, Exception e) {
                            Log.e(TAG, "Error clearing Doze stats: " + e.getMessage());
                        }
                    });
                    return true;
                });
            }
        }

        public void requestWriteSettingsPermission() {
            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(getActivity());
            builder.setTitle(getString(R.string.auto_rotate_brightness_fix_dialog_title));
            builder.setMessage(getString(R.string.auto_rotate_brightness_fix_dialog_text));
            builder.setPositiveButton(getString(R.string.authorize_button_text), (dialogInterface, i) -> {
                Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
                intent.setData(Uri.parse("package:" + getActivity().getPackageName()));
                startActivity(intent);
            });
            builder.setNegativeButton(getString(R.string.deny_button_text), (dialogInterface, i) -> dialogInterface.dismiss());
            builder.show();
        }

        private void showCustomDozePeriodsDialog(SharedPreferences sharedPreferences, Preference preference) {
            ArrayList<String> periods = getSortedCustomDozePeriods(sharedPreferences);
            ArrayList<String> items = new ArrayList<>(periods);
            items.add(getString(R.string.add_custom_doze_period_button));

            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(getActivity());
            builder.setTitle(getString(R.string.custom_doze_periods_setting_title));
            builder.setItems(items.toArray(new String[0]), (dialogInterface, which) -> {
                dialogInterface.dismiss();
                if (which == periods.size()) {
                    showStartTimePicker(sharedPreferences, preference);
                } else {
                    showRemoveCustomDozePeriodDialog(sharedPreferences, preference, periods.get(which));
                }
            });
            builder.setNegativeButton(getString(R.string.close_button_text), (dialogInterface, i) -> dialogInterface.dismiss());
            builder.show();
        }

        private void showRemoveCustomDozePeriodDialog(SharedPreferences sharedPreferences, Preference preference, String period) {
            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(getActivity());
            builder.setTitle(period);
            builder.setMessage(getString(R.string.remove_custom_doze_period_dialog_text));
            builder.setPositiveButton(getString(R.string.remove_menu_item), (dialogInterface, i) -> {
                ArrayList<String> periods = getSortedCustomDozePeriods(sharedPreferences);
                periods.remove(period);
                saveCustomDozePeriods(sharedPreferences, preference, periods);
                dialogInterface.dismiss();
            });
            builder.setNegativeButton(getString(R.string.no_button_text), (dialogInterface, i) -> dialogInterface.dismiss());
            builder.show();
        }

        private void showStartTimePicker(SharedPreferences sharedPreferences, Preference preference) {
            TimePickerDialog dialog = new TimePickerDialog(getActivity(), (view, hourOfDay, minute) ->
                    showEndTimePicker(sharedPreferences, preference, hourOfDay, minute), 22, 0, true);
            dialog.setTitle(getString(R.string.custom_doze_period_start_title));
            dialog.show();
        }

        private void showEndTimePicker(SharedPreferences sharedPreferences, Preference preference, int startHour, int startMinute) {
            TimePickerDialog dialog = new TimePickerDialog(getActivity(), (view, hourOfDay, minute) -> {
                int start = startHour * 60 + startMinute;
                int end = hourOfDay * 60 + minute;
                if (start == end) {
                    MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(getActivity());
                    builder.setTitle(getString(R.string.error_text));
                    builder.setMessage(getString(R.string.custom_doze_period_same_time_error));
                    builder.setPositiveButton(getString(R.string.okay_button_text), (dialogInterface, i) -> dialogInterface.dismiss());
                    builder.show();
                    return;
                }

                ArrayList<String> periods = getSortedCustomDozePeriods(sharedPreferences);
                periods.add(formatTime(startHour, startMinute) + "-" + formatTime(hourOfDay, minute));
                saveCustomDozePeriods(sharedPreferences, preference, periods);
            }, 7, 0, true);
            dialog.setTitle(getString(R.string.custom_doze_period_end_title));
            dialog.show();
        }

        private ArrayList<String> getSortedCustomDozePeriods(SharedPreferences sharedPreferences) {
            Set<String> periodSet = sharedPreferences.getStringSet("customDozePeriods", new LinkedHashSet<String>());
            ArrayList<String> periods = new ArrayList<>(periodSet);
            Collections.sort(periods);
            return periods;
        }

        private void saveCustomDozePeriods(SharedPreferences sharedPreferences, Preference preference, ArrayList<String> periods) {
            sharedPreferences.edit()
                    .putStringSet("customDozePeriods", new LinkedHashSet<>(periods))
                    .apply();
            updateCustomDozePeriodsSummary(preference, sharedPreferences);
            Utils.scheduleNextCustomDozePeriodBoundary(getActivity());
            reloadSettings(getActivity());
        }

        private void updateCustomDozePeriodsSummary(Preference preference, SharedPreferences sharedPreferences) {
            if (preference == null) {
                return;
            }
            ArrayList<String> periods = getSortedCustomDozePeriods(sharedPreferences);
            if (periods.isEmpty()) {
                preference.setSummary(getString(R.string.custom_doze_periods_setting_summary_empty));
            } else {
                preference.setSummary(getString(R.string.custom_doze_periods_setting_summary, android.text.TextUtils.join(", ", periods)));
            }
        }

        private String formatTime(int hour, int minute) {
            return String.format(Locale.US, "%02d:%02d", hour, minute);
        }

        final int POST_NOTIF_PERMISSION_REQUEST_CODE =112;
        public void requestNotificationPermission(){
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ActivityCompat.requestPermissions(getActivity(),
                            new String[]{"android.permission.POST_NOTIFICATIONS"},
                            POST_NOTIF_PERMISSION_REQUEST_CODE);
                }
            } catch (Exception e){

            }
        }

        @Override
        public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults);

            switch (requestCode) {
                case POST_NOTIF_PERMISSION_REQUEST_CODE:
                    Preference showPersistentNotif = findPreference("showPersistentNotif");
                    if (showPersistentNotif == null) break;
                    showPersistentNotif.setEnabled(false);
                    // If request is cancelled, the result arrays are empty.
                    if (grantResults.length > 0 &&
                            grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                        showPersistentNotif.setEnabled(true);

                    }  else {
                        showPersistentNotif.setEnabled(false);
                        PreferenceManager.getDefaultSharedPreferences(getContext())
                                .edit()
                                .putBoolean("showPersistentNotif", false)
                                .apply();
                    }

            }

        }

        private void backupSettings(Uri uri) {
            Context context = requireContext().getApplicationContext();
            Tasks.executeInBackground(context, () -> {
                SettingsBackup.export(context, uri);
                return true;
            }, new Completion<Boolean>() {
                @Override
                public void onSuccess(Context context, Boolean result) {
                    Toast.makeText(context, R.string.backup_settings_success, Toast.LENGTH_SHORT).show();
                }

                @Override
                public void onError(Context context, Exception e) {
                    Log.e(TAG, "Error backing up settings: " + e.getMessage());
                    Toast.makeText(context, context.getString(R.string.backup_settings_error, e.getMessage()), Toast.LENGTH_LONG).show();
                }
            });
        }

        private void confirmRestoreSettings(Uri uri) {
            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity());
            builder.setTitle(getString(R.string.restore_settings_setting_title));
            builder.setMessage(getString(R.string.restore_settings_confirm_text));
            builder.setPositiveButton(getString(R.string.yes_button_text), (dialogInterface, i) -> {
                dialogInterface.dismiss();
                restoreSettings(uri);
            });
            builder.setNegativeButton(getString(R.string.no_button_text), (dialogInterface, i) -> dialogInterface.dismiss());
            builder.show();
        }

        private void restoreSettings(Uri uri) {
            Context context = requireContext().getApplicationContext();
            Tasks.executeInBackground(context, () -> SettingsBackup.restore(context, uri), new Completion<Integer>() {
                @Override
                public void onSuccess(Context context, Integer count) {
                    log("Restored " + count + " settings");
                    if (Utils.isMyServiceRunning(ForceDozeService.class, context)) {
                        LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent("reload-settings"));
                    }
                    Toast.makeText(context, context.getString(R.string.restore_settings_success, count), Toast.LENGTH_SHORT).show();
                    if (getActivity() != null) {
                        // rebuild the preference screen with the restored values
                        getActivity().recreate();
                    }
                }

                @Override
                public void onError(Context context, Exception e) {
                    Log.e(TAG, "Error restoring settings: " + e.getMessage());
                    Toast.makeText(context, context.getString(R.string.restore_settings_error, e.getMessage()), Toast.LENGTH_LONG).show();
                }
            });
        }

        public void resetForceDoze() {
            log("Starting ForceDoze reset procedure");
            if (Utils.isMyServiceRunning(ForceDozeService.class, getActivity())) {
                log("Stopping ForceDozeService");
                getActivity().stopService(new Intent(getActivity(), ForceDozeService.class));
            }
            log("Enabling sensors, just in case they are disabled");
            executeCommand("dumpsys sensorservice enable");
            log("Disabling and re-enabling Doze mode");
            if (Utils.isDeviceRunningOnN()) {
                executeCommand("dumpsys deviceidle disable all");
                executeCommand("dumpsys deviceidle enable all");
            } else {
                executeCommand("dumpsys deviceidle disable");
                executeCommand("dumpsys deviceidle enable");
            }
            log("Resetting app preferences");
            PreferenceManager.getDefaultSharedPreferences(getActivity()).edit().clear().apply();
            log("Trying to revoke android.permission.DUMP");
            executeCommand("pm revoke com.akylas.enforcedoze android.permission.DUMP");
            executeCommand("pm revoke com.akylas.enforcedoze android.permission.READ_LOGS");
            executeCommand("pm revoke com.akylas.enforcedoze android.permission.READ_PHONE_STATE");
            executeCommand("pm revoke com.akylas.enforcedoze android.permission.WRITE_SECURE_SETTINGS");
            executeCommand("pm revoke com.akylas.enforcedoze android.permission.WRITE_SETTINGS");
            log("ForceDoze reset procedure complete");
            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(getActivity());
            builder.setTitle(getString(R.string.reset_complete_dialog_title));
            builder.setMessage(getString(R.string.reset_complete_dialog_text));
            builder.setPositiveButton(getString(R.string.okay_button_text), (dialogInterface, i) -> {
                dialogInterface.dismiss();
                ProcessPhoenix.triggerRebirth(getActivity());
            });
            builder.show();
        }

        private void setPreferenceState(Preference pref, boolean enabled, int summaryResId) {
            if (pref == null) return;
            pref.setEnabled(enabled);
            pref.setSummary(getString(summaryResId));
        }

        public void toggleRootFeatures(final boolean enabled) {
            cachedRootEnabled = enabled;
            if (getActivity() != null) {
                getActivity().runOnUiThread(() -> {
                    Preference turnOffDataInDoze = findPreference("turnOffDataInDoze");
                    Preference dozeNotificationBlocklist = findPreference("blacklistAppNotifications");
                    Preference dozeAppBlocklist = findPreference("blacklistApps");
                    Preference turnOffAllSensorsInDoze = findPreference("turnOffAllSensorsInDoze");
                    Preference turnOnBatterySaverInDoze = findPreference("turnOnBatterySaverInDoze");
                    Preference turnOffBiometricsInDoze = findPreference("turnOffBiometricsInDoze");
                    Preference turnOnAirplaneInDoze = findPreference("turnOnAirplaneInDoze");
                    Preference turnOffBluetoothInDoze = findPreference("turnOffBluetoothInDoze");
                    Preference turnOffGPSInDoze = findPreference("turnOffGPSInDoze");
                    Preference whitelistAppsFromDozeMode = findPreference("whitelistAppsFromDozeMode");
                    Preference useQuickDoze = findPreference("useQuickDoze");

                    setPreferenceState(turnOffDataInDoze, enabled, R.string.disable_data_during_doze_setting_summary);
                    setPreferenceState(dozeNotificationBlocklist, enabled, R.string.notif_blocklist_setting_summary);
                    setPreferenceState(dozeAppBlocklist, enabled, R.string.app_blocklist_setting_summary);
                    setPreferenceState(turnOffAllSensorsInDoze, enabled, R.string.disable_all_sensors_setting_summary);
                    if (useQuickDoze != null) {
                        useQuickDoze.setVisible(Build.VERSION.SDK_INT >= ForceDozeService.QUICK_DOZE_MIN_SDK);
                    }
                    setPreferenceState(useQuickDoze, enabled, R.string.quick_doze_setting_summary);
                    setPreferenceState(turnOnBatterySaverInDoze, enabled, R.string.enable_battery_saver_setting_summary);
                    setPreferenceState(turnOffBiometricsInDoze, enabled, R.string.disable_biometrics_setting_summary);
                    setPreferenceState(turnOnAirplaneInDoze, enabled, R.string.enable_airplane_setting_summary);
                    setPreferenceState(turnOffBluetoothInDoze, enabled, R.string.disable_bluetooth_setting_summary);
                    setPreferenceState(turnOffGPSInDoze, enabled, R.string.disable_gps_setting_summary);
                    setPreferenceState(whitelistAppsFromDozeMode, enabled, enabled ? R.string.whitelist_apps_setting_summary : R.string.root_required_text);
                    Preference rootBanner = findPreference("rootNeededBanner");
                    if (rootBanner != null) {
                        rootBanner.setVisible(!enabled);
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        Preference turnOffWiFiInDoze = findPreference("turnOffWiFiInDoze");
                        setPreferenceState(turnOffWiFiInDoze, enabled, R.string.disable_wifi_during_doze_setting_summary);
                        if (!enabled) {
                            PreferenceManager.getDefaultSharedPreferences(getContext())
                                    .edit()
                                    .putBoolean("turnOffWiFiInDoze", false)
                                    .apply();
                        }
                    }
                    if (!enabled) {
                        PreferenceManager.getDefaultSharedPreferences(getContext())
                                .edit()
                                .putBoolean("turnOnBatterySaverInDoze", false)
                                .putBoolean("turnOffAllSensorsInDoze", false)
                                .putBoolean("useQuickDoze", false)
                                .putBoolean("turnOffBiometricsInDoze", false)
                                .putBoolean("turnOnAirplaneInDoze", false)
                                .putBoolean("turnOffBluetoothInDoze", false)
                                .putBoolean("turnOffGPSInDoze", false)
                                .apply();
                    }
                });
            }
        }

        public void executeCommand(final String command) {
            if (isSuAvailable) {
                executeCommandWithRoot(command);
            } else {
                executeCommandWithoutRoot(command);
            }
        }


        public void executeCommandWithRoot(final String command) {
            boolean useShizuku = Utils.isShizukuMode(getActivity());
            if (useShizuku && isShizukuAvailable) {
                shizukuHandler.executeCommand(command, (commandCode, exitCode, stdout, stderr) -> {
                    if (exitCode == 0) {
                        toggleRootFeatures(true);
                    } else {
                        toggleRootFeatures(false);
                    }
                }, false);
                return;
            }
            AsyncTask.execute(() -> {
                if (rootSession != null) {
                    rootSession.addCommand(command, 0, (Shell.OnCommandResultListener2) (commandCode, exitCode, STDOUT, STDERR) -> printShellOutput(STDOUT));
                } else {
                    rootSession = new Shell.Builder().
                            useSU().
                            setWatchdogTimeout(5).
                            setMinimalLogging(true).
                            open((success, reason) -> {
                                if (reason != Shell.OnShellOpenResultListener.SHELL_RUNNING) {
                                    log("Error opening root shell: exitCode " + reason);
                                    isSuAvailable = false;
                                    toggleRootFeatures(false);
                                } else {
                                    rootSession.addCommand(command, 0, (Shell.OnCommandResultListener2) (commandCode, exitCode, STDOUT, STDERR) -> {
                                        printShellOutput(STDOUT);
                                        isSuAvailable = true;
                                        toggleRootFeatures(true);
                                    });
                                }
                            });
                }
            });
        }

        public void executeCommandWithoutRoot(final String command) {
            AsyncTask.execute(() -> {
                if (nonRootSession != null) {
                    nonRootSession.addCommand(command, 0, (Shell.OnCommandResultListener2) (commandCode, exitCode, STDOUT, STDERR) -> printShellOutput(STDOUT));
                } else {
                    nonRootSession = new Shell.Builder().
                            useSH().
                            setWatchdogTimeout(5).
                            setMinimalLogging(true).
                            open((success, reason) -> {
                                if (reason != Shell.OnShellOpenResultListener.SHELL_RUNNING) {
                                    log("Error opening shell: exitCode " + reason);
//                                    isSuAvailable = false;
                                } else {
                                    nonRootSession.addCommand(command, 0, (Shell.OnCommandResultListener2) (commandCode, exitCode, STDOUT, STDERR) -> {
                                        printShellOutput(STDOUT);
//                                        isSuAvailable = false;
                                    });
                                }
                            });
                }
            });
        }

        public void printShellOutput(List<String> output) {
            if (!output.isEmpty()) {
                for (String s : output) {
                    log(s);
                }
            }
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, @Nullable String key) {
            if ("customDozePeriods".equals(key)) {
                updateCustomDozePeriodsSummary(findPreference("customDozePeriods"), sharedPreferences);
            }
            if (getActivity() != null) {
                reloadSettings(getActivity());
            }
        }
    }
}

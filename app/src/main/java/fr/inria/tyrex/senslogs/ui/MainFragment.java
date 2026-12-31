package fr.inria.tyrex.senslogs.ui;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import androidx.appcompat.app.AlertDialog;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.google.android.material.snackbar.Snackbar;

import androidx.core.app.ActivityOptionsCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.core.util.Pair;

import android.text.Html;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.widget.CompoundButton;
import android.widget.ExpandableListView;

import java.io.IOException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import fr.inria.tyrex.senslogs.Application;
import fr.inria.tyrex.senslogs.R;
import fr.inria.tyrex.senslogs.control.LogsManager;
import fr.inria.tyrex.senslogs.control.PreferencesManager;
import fr.inria.tyrex.senslogs.control.Recorder;
import fr.inria.tyrex.senslogs.control.SensorsManager;
import fr.inria.tyrex.senslogs.model.log.Log;
import fr.inria.tyrex.senslogs.model.sensors.AndroidSensor;
import fr.inria.tyrex.senslogs.model.sensors.Sensor;
import fr.inria.tyrex.senslogs.ui.dialog.CalibrationSensorDialog;
import fr.inria.tyrex.senslogs.ui.dialog.InformationSensorDialog;
import fr.inria.tyrex.senslogs.ui.dialog.SettingsSensorDialog;
import fr.inria.tyrex.senslogs.ui.listadapter.SensorListAdapter;

import static fr.inria.tyrex.senslogs.ui.listadapter.SensorListAdapter.Group;

/**
 * This fragment shows a list of available sensors by their category. User can select any sensors
 * in order to record its data. User can also modify sensors properties.
 */
public class MainFragment extends Fragment {

    private final static int REQUEST_CODE_RECORDER = 1;
    private final static int REQUEST_CODE_LOGS = 2;

    private SensorsManager mSensorsManager;
    private PreferencesManager mPreferencesManager;
    private Recorder mRecorder;
    private LogsManager mLogManager;

    private View mRootView;
    private MenuItem mActionLogMenuItem;

    private SensorListAdapter mListAdapter;

    private final ActivityResultLauncher<String[]> mSensorPermissionsLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                    results -> unselectSensorsWithoutPermission());

    private final ActivityResultLauncher<String> mNotificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                    granted -> mStartRecordingOnResume = true);

    // A scene transition started before resume never ends and leaves RecordActivity invisible.
    private boolean mStartRecordingOnResume = false;

    private AlertDialog mInterruptedDialog;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(true);

        mSensorsManager = ((Application) getActivity().getApplication()).getSensorsManager();
        mPreferencesManager = ((Application) getActivity().getApplication()).getPreferences();
        mRecorder = ((Application) getActivity().getApplication()).getRecorder();
        mLogManager = ((Application) getActivity().getApplication()).getLogsManager();

        getParentFragmentManager().setFragmentResultListener(SettingsSensorDialog.RESULT_SETTINGS_CHANGED,
                this, (requestKey, result) -> unselectSensorsWithoutPermission());


    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle savedInstanceState) {

        mRootView = inflater.inflate(R.layout.fragment_sensors, parent, false);

        fillList();

        mRootView.findViewById(R.id.start_pause).setOnClickListener(v -> onPlayClick());

        return mRootView;
    }

    @Override
    public void onResume() {
        super.onResume();
        updateStartButton();
        if (mStartRecordingOnResume) {
            mStartRecordingOnResume = false;
            startRecording();
        } else if (mRecorder.hasSession()) {
            startActivityForResult(new Intent(getActivity(), RecordActivity.class), REQUEST_CODE_RECORDER);
        } else {
            offerInterruptedRecording();
        }
    }

    private void offerInterruptedRecording() {
        final Log interrupted = mLogManager.getActiveLog();
        if (interrupted == null || (mInterruptedDialog != null && mInterruptedDialog.isShowing())) {
            return;
        }
        final String startDate = DateFormat.getDateTimeInstance().format(
                interrupted.getRecordTimes().startTime * 1000);
        mInterruptedDialog = new AlertDialog.Builder(getActivity())
                .setTitle(R.string.record_interrupted_title)
                .setMessage(getString(R.string.record_interrupted_message, startDate))
                .setCancelable(false)
                .setPositiveButton(R.string.record_interrupted_save, (dialog, which) -> {
                    try {
                        onLogSaved(mRecorder.recover(interrupted,
                                getString(R.string.record_interrupted_name, new SimpleDateFormat(
                                        "yyyy-MM-dd HH-mm", Locale.US).format(
                                        interrupted.getRecordTimes().startTime * 1000))));
                    } catch (IOException e) {
                        android.util.Log.e(Application.LOG_TAG, "Cannot recover interrupted record", e);
                    }
                })
                .setNegativeButton(R.string.record_interrupted_discard,
                        (dialog, which) -> mRecorder.discard(interrupted))
                .show();
    }

    private void updateStartButton() {
        boolean hasRecordableSensor = false;
        for (Map.Entry<Sensor, Sensor.Settings> entry : mPreferencesManager.getSelectedSensors().entrySet()) {
            if (entry.getKey().checkPermission(getContext(), entry.getValue())) {
                hasRecordableSensor = true;
                break;
            }
        }
        View startButton = mRootView.findViewById(R.id.start_pause);
        startButton.setEnabled(hasRecordableSensor);
        startButton.setAlpha(hasRecordableSensor ? 1f : 0.3f);
    }


    @Override
    public void onCreateOptionsMenu(final Menu menu, MenuInflater inflater) {
        getActivity().getMenuInflater().inflate(R.menu.main, menu);

        mActionLogMenuItem = menu.findItem(R.id.action_logs);

        mActionLogMenuItem.getActionView().setOnClickListener(v ->
                menu.performIdentifierAction(mActionLogMenuItem.getItemId(), 0));

        mActionLogMenuItem.setVisible(mLogManager.getLogs().size() != 0);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.action_logs) {
            startLogsActivity(null);
        } else if (item.getItemId() == R.id.action_privacy_policy) {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse(getString(R.string.privacy_policy_url))));
        }

        return true;
    }


    private void fillList() {

        List<Sensor> availableSensors = mSensorsManager.getAvailableSensors();

        Collections.sort(availableSensors, (sensor1, sensor2) -> {
            int compareCategoryResult = Sensor.Category.compareTo(
                    sensor1.getCategory(), sensor2.getCategory());
            if (compareCategoryResult != 0) {
                return compareCategoryResult;
            }
            return sensor1.getName().
                    compareTo(sensor2.getName());
        });


        LinkedList<Group> mGroupList = new LinkedList<>();

        Sensor.Category lastCategory = null;
        for (Sensor sensor : availableSensors) {
            if (lastCategory != sensor.getCategory()) {
                mGroupList.add(new Group(sensor.getCategory()));
            }
            mGroupList.getLast().sensors.add(sensor);
            lastCategory = sensor.getCategory();
        }

        final SensorListAdapter listAdapter = new SensorListAdapter(getActivity(), mGroupList,
                mPreferencesManager, mSensorsManager);
        mListAdapter = listAdapter;
        final ExpandableListView listViewSensors = mRootView.findViewById(R.id.sensors_list);
        listViewSensors.setAdapter(listAdapter);

        listViewSensors.setOnChildClickListener((parent, v, groupPosition, childPosition, id) -> {
            onAndroidSensorClick((Sensor) listAdapter.getChild(groupPosition, childPosition));
            return true;
        });

        listAdapter.setOnSettingsClickListener(MainFragment.this::onSettingsClick);

        listAdapter.setOnCalibrationClickListener(MainFragment.this::onCalibrationClick);

        listAdapter.setOnCheckboxClickListener(MainFragment.this::onCheckboxClick);
    }

    private void onAndroidSensorClick(Sensor sensor) {
        if (!(sensor instanceof AndroidSensor)) {
            return;
        }
        FragmentManager fm = getFragmentManager();
        DialogFragment newFragment = InformationSensorDialog.newInstance(
                (AndroidSensor) sensor);
        newFragment.show(fm, "fragment_information_sensor");
    }

    private void onSettingsClick(Sensor sensor) {
        FragmentManager fm = getFragmentManager();
        DialogFragment newFragment = SettingsSensorDialog.newInstance(sensor);
        newFragment.show(fm, "fragment_settings_sensor");
    }

    private void onCalibrationClick(Sensor sensor) {
        FragmentManager fm = getFragmentManager();
        DialogFragment newFragment = CalibrationSensorDialog.newInstance(sensor);
        newFragment.show(fm, "fragment_calibration_sensor");
    }

    public void onCheckboxClick(Sensor sensor, boolean isChecked, CompoundButton view) {
        mPreferencesManager.setChecked(sensor, isChecked);

        Sensor.Settings settings = mPreferencesManager.getSettings(sensor);
        if (isChecked && !sensor.checkPermission(getContext(), settings)) {
            view.setChecked(false);
            mSensorPermissionsLauncher.launch(sensor.getRequiredPermissions(settings));
        }
        updateStartButton();
    }

    private void unselectSensorsWithoutPermission() {
        for (Map.Entry<Sensor, Sensor.Settings> entry : mPreferencesManager.getSelectedSensors().entrySet()) {
            if (!entry.getKey().checkPermission(getContext(), entry.getValue())) {
                mPreferencesManager.setChecked(entry.getKey(), false);
            }
        }
        mListAdapter.notifyDataSetChanged();
        updateStartButton();
    }


    private void onPlayClick() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                getContext().checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            mNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        } else {
            startRecording();
        }
    }

    private void startRecording() {
        try {
            mRecorder.play();
        } catch (IOException e) {
            e.printStackTrace();
            android.util.Log.e(Application.LOG_TAG, "Something bad happened with file creation");
        }

        Intent intent = new Intent(getActivity(), RecordActivity.class);

        View playerView = mRootView.findViewById(R.id.player);
        View startPauseButton = mRootView.findViewById(R.id.start_pause);
        View timerView = mRootView.findViewById(R.id.timer);

        Pair<View, String> pair1 = Pair.create(playerView, playerView.getTransitionName());
        Pair<View, String> pair2 = Pair.create(startPauseButton, startPauseButton.getTransitionName());
        Pair<View, String> pair3 = Pair.create(timerView, timerView.getTransitionName());

        ActivityOptionsCompat options = ActivityOptionsCompat.makeSceneTransitionAnimation(getActivity(),
                pair1, pair2, pair3);
        getActivity().startActivityFromFragment(this, intent, REQUEST_CODE_RECORDER, options.toBundle());
    }



    private void startLogsActivity(Log log) {

        Intent intent = new Intent(getActivity(), LogsActivity.class);

        if (log != null) {
            intent.putExtra(LogsFragment.INPUT_LOG, mLogManager.getLogs().indexOf(log));
        }

        startActivityForResult(intent, REQUEST_CODE_LOGS);
        getActivity().overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode != REQUEST_CODE_RECORDER && requestCode != REQUEST_CODE_LOGS) {
            return;
        }

        if (requestCode == REQUEST_CODE_RECORDER &&
                resultCode == Activity.RESULT_OK &&
                data != null &&
                data.hasExtra(RecordFragment.RESULT_LOG)) {

            final Log log = mLogManager.getLogs().get(data.getIntExtra(RecordFragment.RESULT_LOG, -1));

            if (log != null) {
                onLogSaved(log);
                return;
            }
        }

        updateLogsMenuItem();
    }

    private void onLogSaved(Log log) {
        Snackbar.make(mRootView, Html.fromHtml(String.format(
                        getString(R.string.record_data_saved), log.getName())),
                        Snackbar.LENGTH_LONG)
                .setAction(R.string.record_data_saved_see, view -> startLogsActivity(log))
                .show();
        updateLogsMenuItem();
    }

    private void updateLogsMenuItem() {
        if (mActionLogMenuItem != null &&
                !mActionLogMenuItem.isVisible() &&
                mLogManager.getLogs().size() > 0) {

            mActionLogMenuItem.setVisible(true);
            Animation fade_in = AnimationUtils.loadAnimation(getActivity(), android.R.anim.fade_in);
            fade_in.setInterpolator(new AccelerateInterpolator());
            fade_in.setDuration(1000);

            mActionLogMenuItem.getActionView().startAnimation(fade_in);

        } else if (mActionLogMenuItem != null && mLogManager.getLogs().size() == 0) {
            mActionLogMenuItem.setVisible(false);
        }
    }


}
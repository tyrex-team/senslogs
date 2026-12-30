package fr.inria.tyrex.senslogs.control;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import android.util.Pair;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.LinkedList;
import java.util.Map;

import fr.inria.tyrex.senslogs.R;
import fr.inria.tyrex.senslogs.model.FieldsWritableObject;
import fr.inria.tyrex.senslogs.model.PositionReference;
import fr.inria.tyrex.senslogs.model.log.CalibrationLog;
import fr.inria.tyrex.senslogs.model.log.Log;
import fr.inria.tyrex.senslogs.model.sensors.CameraRecorder;
import fr.inria.tyrex.senslogs.model.sensors.Sensor;

/**
 * Handle timers and record sensors data
 */
public class Recorder {


    private final Context mContext;
    private final LogsManager mLogsManager;
    private final PreferencesManager mPreferencesManager;

    private RecorderWriter mRecorderWriter;
    private Log mLog;

    private Map<Sensor, Sensor.Settings> mSensorsAndSettings;
    private LinkedList<PositionReference> mReferences;


    private boolean isRecording = false;
    private boolean isInitialized = false;

    public Recorder(Context context, LogsManager logsManager,
                    PreferencesManager preferencesManager) {
        mContext = context;
        mLogsManager = logsManager;
        mPreferencesManager = preferencesManager;
        mReferences = new LinkedList<>();
    }


    public boolean isRecording() {
        return isRecording;
    }

    public boolean isRecording(Sensor sensor) {
        return mSensorsAndSettings.containsKey(sensor);
    }

    private void init(@NonNull Map<Sensor, Sensor.Settings> sensorsAndSettings,
                      @Nullable CalibrationLog.Type calibration)
            throws FileNotFoundException {

        // Store sensors and their settings
        mSensorsAndSettings = sensorsAndSettings;

        mLog = calibration != null ?
                CalibrationLog.create(calibration, mSensorsAndSettings.keySet()) :
                new Log(mSensorsAndSettings.keySet());

        mLog.init(mContext);
        mReferences.clear();

        // We need to create a new instance because writer is used during zip creation task
        mRecorderWriter = new RecorderWriter(mContext);
        mRecorderWriter.init(mLog);

        if (calibration == null) {
            mLogsManager.setActiveLog(mLog);
        }
    }

    public boolean hasSession() {
        return isInitialized;
    }


    public void play() throws FileNotFoundException {
        play(mPreferencesManager.getSelectedSensors(), null);
    }

    public void play(Map<Sensor, Sensor.Settings> sensorsAndSettings, CalibrationLog.Type calibration)
            throws FileNotFoundException {

        if (isRecording) return;


        // Need to init some properties for the first play
        if (!isInitialized) {
            init(sensorsAndSettings, calibration);
            isInitialized = true;
        }


        // Start and listen sensors
        for (final Map.Entry<Sensor, Sensor.Settings> sensorAndSetting : mSensorsAndSettings.entrySet()) {

            final Sensor sensor = sensorAndSetting.getKey();
            final Sensor.Settings settings = sensorAndSetting.getValue();

            if (sensor instanceof CameraRecorder) {
                mRecorderWriter.updateVideoPaths(settings);
                sensor.setListener((diffTimeSystem, diffTimeSensor, objects) ->
                        mRecorderWriter.asycWrite(CameraRecorder.FRAMES, diffTimeSystem, diffTimeSensor, objects));
            }

            if (sensor instanceof FieldsWritableObject) {
                sensor.setListener(new Sensor.Listener() {
                    @Override
                    public void onNewValues(double diffTimeSystem, double diffTimeSensor, Object[] objects) {
                        mRecorderWriter.asycWrite(sensor, diffTimeSystem, diffTimeSensor, objects);
                    }
                });
            }

            // Some sensors take a long time to start but have to be run on UI thread
            if (sensor.mustRunOnUiThread()) {
                sensor.start(mContext, settings, mLog.getRecordTimes());
            } else {
                new Thread(() -> sensor.start(mContext, settings, mLog.getRecordTimes())).start();
            }
        }

        startRecordingService();
        startTimer();
        isRecording = true;
    }


    public void pause() {

        if (!isRecording) return;

        stopTimer();

        for (final Sensor sensor : mSensorsAndSettings.keySet()) {

            sensor.setListener(null);

            if (sensor.mustRunOnUiThread()) {
                sensor.stop(mContext);
            } else {
                new Thread(() -> sensor.stop(mContext)).start();
            }
        }

        mLog.getRecordTimes().endTime = System.currentTimeMillis() / 1e3d;
        if (!(mLog instanceof CalibrationLog)) {
            mLogsManager.setActiveLog(mLog);
        }
        isRecording = false;
    }


    public void cancel() throws IOException {

        if (isRecording) {
            pause();
        }
        resetTimer();
        mRecorderWriter.finish();
        mRecorderWriter.removeFiles();
        isInitialized = false;
        isRecording = false;
        mLogsManager.clearActiveLog();
        stopRecordingService();
    }


    public Log save(String title) throws IOException {
        return save(title, null, null, null);
    }

    public Log save(String title, String user, String positionOrientation, String comment) throws IOException {

        mRecorderWriter.writeReferences(mReferences);
        mRecorderWriter.finish();

        resetTimer();

        archive(mRecorderWriter, mLog, title, user, positionOrientation, comment);

        isInitialized = false;
        stopRecordingService();

        return mLog;
    }

    /**
     * Saves what an interrupted session wrote before its process died; position references are lost.
     */
    public Log recover(Log log, String title) throws IOException {
        File folder = log.getTemporaryFolder();
        if (log.getRecordTimes().endTime == 0) {
            long lastWrite = folder.lastModified();
            for (File file : folder.listFiles()) {
                lastWrite = Math.max(lastWrite, file.lastModified());
            }
            log.getRecordTimes().endTime = lastWrite / 1e3d;
        }

        RecorderWriter writer = new RecorderWriter(mContext);
        writer.attach(log);
        archive(writer, log, title, null, null, null);
        return log;
    }

    public void discard(Log log) {
        RecorderWriter writer = new RecorderWriter(mContext);
        writer.attach(log);
        writer.removeFiles();
        mLogsManager.clearActiveLog();
    }

    private void archive(final RecorderWriter writer, Log log, String title, String user,
                         String positionOrientation, String comment) throws IOException {

        // Set title to unknown if null and replace non word characters by underscore
        if (title == null || title.isEmpty()) {
            title = mContext.getString(R.string.record_finished_empty_filename);
        }
        String filename = title.replaceAll("\\W+", "_");

        log.setName(title);
        log.setUser(user);
        log.setComment(comment);
        log.setPositionOrientation(positionOrientation);
        log.setUncompressedSize(writer.getDataSize());


        // Create Zip File
        final Pair<File, ZipCreationTask> zipCreationPair = writer.createZipFile(filename, log);
        final File zipFile = zipCreationPair.first;
        final ZipCreationTask zipTask = zipCreationPair.second;

        log.setZipCreationTask(zipTask);

        zipTask.addListener(new ZipCreationTask.ZipCreationListener() {
            @Override
            public void onProgress(File currentFile, float ratio) {
            }

            @Override
            public void onTaskFinished(File outputFile, long fileSize) {
                // Remove files when recorder finished
                writer.removeFiles();
                zipTask.removeListener(this);
            }
        });

        log.setZipFile(zipFile);

        mLogsManager.addLog(log);
        mLogsManager.clearActiveLog();
    }


    public Log.RecordTimes getRecordTimes() {
        return mLog.getRecordTimes();
    }


    public void addReference(double latitude, double longitude, Float level) {
        double elapsedTime = System.currentTimeMillis() / 1e3d - mLog.getRecordTimes().startTime;
        mReferences.add(new PositionReference(elapsedTime, latitude, longitude, level));
    }

    public void removeLastReference() {
        mReferences.pollLast();
    }


    //<editor-fold desc="DataSize">
    public long getDataSize() {
        return mRecorderWriter.getDataSize();
    }
    //</editor-fold>


    //<editor-fold desc="Timer">
    private long firstTime;
    private long computeTime;

    public long getCurrentTime() {
        return isRecording ? computeTime + System.currentTimeMillis() - firstTime : computeTime;
    }

    private void startTimer() {
        firstTime = System.currentTimeMillis();
    }

    private void stopTimer() {
        computeTime += System.currentTimeMillis() - firstTime;
    }

    private void resetTimer() {
        computeTime = 0;
    }
    //</editor-fold>


    //<editor-fold desc="Service">

    private void startRecordingService() {
        Intent intent = new Intent(mContext, RecordingService.class)
                .putExtra(RecordingService.EXTRA_FOREGROUND_SERVICE_TYPES, getForegroundServiceTypes());
        ContextCompat.startForegroundService(mContext, intent);
    }

    private void stopRecordingService() {
        mContext.stopService(new Intent(mContext, RecordingService.class));
    }

    private int getForegroundServiceTypes() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return 0;
        }
        int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        for (Map.Entry<Sensor, Sensor.Settings> entry : mSensorsAndSettings.entrySet()) {
            if (!entry.getKey().checkPermission(mContext, entry.getValue())) {
                continue;
            }
            for (String permission : entry.getKey().getRequiredPermissions(entry.getValue())) {
                switch (permission) {
                    case Manifest.permission.ACCESS_FINE_LOCATION:
                    case Manifest.permission.ACCESS_COARSE_LOCATION:
                        types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
                        break;
                    case Manifest.permission.CAMERA:
                        types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
                        break;
                    case Manifest.permission.RECORD_AUDIO:
                        types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
                        break;
                }
            }
        }
        return types;
    }
    //</editor-fold>


}


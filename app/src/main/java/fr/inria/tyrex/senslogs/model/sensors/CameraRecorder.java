package fr.inria.tyrex.senslogs.model.sensors;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.OutputConfiguration;
import android.media.CamcorderProfile;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import fr.inria.tyrex.senslogs.R;
import fr.inria.tyrex.senslogs.model.FieldsWritableObject;
import fr.inria.tyrex.senslogs.model.log.Log;

import static android.media.CamcorderProfile.QUALITY_1080P;
import static android.media.CamcorderProfile.QUALITY_480P;
import static android.media.CamcorderProfile.QUALITY_720P;
import static android.media.CamcorderProfile.QUALITY_CIF;

/**
 * Video Recorder
 *
 * @author Mark - Initial class here: https://stackoverflow.com/questions/37767511/camera2-video-recording-without-preview-on-android-mp4-output-file-not-fully-pl
 * @author Thibaud - Keep the same process but fit for customization
 */
public class CameraRecorder extends Sensor {

    transient private final static String CAMERA_THREAD = "camera";


    /*
     * Threading for Camera
     */
    transient private HandlerThread mBackgroundThread;
    transient private Handler mBackgroundHandler;


    /*
     * Core attributes: recorder, manager, device and session
     */
    transient private MediaRecorder mMediaRecorder;
    transient private CameraManager mCameraManager;
    transient private CameraDevice mCameraDevice;
    transient private CameraCaptureSession mPreviewSession;


    /*
     * Settings
     */
    transient private Settings mSettings;
    transient private String mVideoPath;
    transient private double mTimestampStart;
    transient private Log.RecordTimes mRecordTimes;
    transient private boolean mRealtimeTimestamps;
    transient private String mVideoName;
    transient private String mCameraId;
    transient private String mPhysicalCameraId;


    /**
     * Timestamps of the frames sent to the video, written next to it
     */
    public static final FieldsWritableObject FRAMES = new FieldsWritableObject() {
        @Override
        public String getStorageFileName(Context context) {
            return context.getString(R.string.file_name_camera_frames);
        }

        @Override
        public String getWebPage(Resources res) {
            return res.getString(R.string.webpage_camera_frames);
        }

        @Override
        public String getFileExtension() {
            return "txt";
        }

        @Override
        public String getFieldsDescription(Resources res) {
            return res.getString(R.string.description_camera_frames);
        }

        @Override
        public String[] getFields(Resources res) {
            return res.getStringArray(R.array.fields_camera_frames);
        }
    };


    transient private static CameraRecorder instance;

    public static CameraRecorder getInstance() {
        if (instance == null) {
            instance = new CameraRecorder();
        }
        return instance;
    }

    /**
     * Constructor
     */
    public CameraRecorder() {
        super(TYPE_CAMERA, Category.OTHER);
    }

    @Override
    public String getName() {
        return "Camera";
    }

    @Override
    public String getStringType() {
        return null;
    }

    @Override
    public String getStorageFileName(Context context) {
        return context.getString(R.string.file_name_camera);
    }

    @Override
    public String getWebPage(Resources res) {
        return res.getString(R.string.webpage_camera);
    }

    @Override
    public String getFileExtension() {
        return "mp4";
    }

    @Override
    public boolean exists(Context context) {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA);
    }

    @Override
    public String[] getRequiredPermissions(Sensor.Settings settings) {
        if (settings instanceof Settings && ((Settings) settings).muteAudio) {
            return new String[]{Manifest.permission.CAMERA};
        }
        return new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO};
    }

    @Override
    public void start(Context context, Sensor.Settings settings, Log.RecordTimes recordTimes) {

        mCameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        mRecordTimes = recordTimes;

        if (!(settings instanceof Settings)) {
            settings = getDefaultSettings();
        }

        if (!checkPermission(context, settings)) {
            return;
        }

        mSettings = (Settings) settings;

        if (mVideoPath == null) {
            throw new RuntimeException("Video path is not set");
        }
        startInternal(mVideoPath);
    }

    public void setVideoPath(String videoPath) {
        mVideoPath = videoPath;
    }

    /**
     * Start the camera recording process
     *
     * @param videoPath The path where the video will be stored
     */
    public void startInternal(String videoPath) {

        mBackgroundThread = new HandlerThread(CAMERA_THREAD);
        mBackgroundThread.start();
        mBackgroundHandler = new Handler(mBackgroundThread.getLooper());


        try {
            mCameraId = mSettings.cameraId == null ? getDefaultCameraId(mCameraManager) : mSettings.cameraId;
            mPhysicalCameraId = mSettings.physicalCameraId;
            CameraCharacteristics characteristics = mCameraManager.getCameraCharacteristics(
                    mPhysicalCameraId == null ? mCameraId : mPhysicalCameraId);
            Integer sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            Integer timestampSource = characteristics.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
            mRealtimeTimestamps = timestampSource != null &&
                    timestampSource == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME;
            mVideoName = new File(videoPath).getName();

            CamcorderProfile profile = CamcorderProfile.get(Integer.parseInt(mCameraId),
                    mSettings.outputQuality.profile);

            mMediaRecorder = new MediaRecorder();
            if (!mSettings.muteAudio) {
                mMediaRecorder.setAudioSource(MediaRecorder.AudioSource.UNPROCESSED);
            }
            mMediaRecorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            mMediaRecorder.setOutputFormat(profile.fileFormat);
            mMediaRecorder.setVideoFrameRate(profile.videoFrameRate);
            mMediaRecorder.setVideoSize(profile.videoFrameWidth, profile.videoFrameHeight);
            mMediaRecorder.setVideoEncodingBitRate(profile.videoBitRate);
            mMediaRecorder.setVideoEncoder(profile.videoCodec);
            if (!mSettings.muteAudio) {
                mMediaRecorder.setAudioEncodingBitRate(profile.audioBitRate);
                mMediaRecorder.setAudioChannels(profile.audioChannels);
                mMediaRecorder.setAudioSamplingRate(profile.audioSampleRate);
                mMediaRecorder.setAudioEncoder(profile.audioCodec);
            }
            mMediaRecorder.setOutputFile(videoPath);
            mMediaRecorder.setOrientationHint(sensorOrientation == null ? 0 : sensorOrientation);
            mMediaRecorder.prepare();

            mCameraManager.openCamera(mCameraId, cameraDeviceStateCallback, mBackgroundHandler);

        } catch (IOException | CameraAccessException | SecurityException e) {
            e.printStackTrace();
        }


    }


    /**
     * Stop the camera recording process
     */
    @Override
    public void stop(Context context) {

        if (mPreviewSession != null) {
            mPreviewSession.close();
            mPreviewSession = null;
        }

        if (mCameraDevice != null) {
            mCameraDevice.close();
            mCameraDevice = null;
        }

        if (mMediaRecorder != null) {
            mMediaRecorder.stop();
            mMediaRecorder.reset();
            mMediaRecorder.release();
        }

        mBackgroundThread.quitSafely();
        try {
            mBackgroundThread.join();
            mBackgroundThread = null;
            mBackgroundHandler = null;
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }


    private final CameraDevice.StateCallback
            cameraDeviceStateCallback = new CameraDevice.StateCallback() {

        @Override
        public void onOpened(@NonNull CameraDevice camera) {
            mCameraDevice = camera;
            try {
                OutputConfiguration output = new OutputConfiguration(mMediaRecorder.getSurface());
                if (mPhysicalCameraId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    output.setPhysicalCameraId(mPhysicalCameraId);
                }
                camera.createCaptureSessionByOutputConfigurations(Collections.singletonList(output),
                        cameraCaptureSessionStateCallback, mBackgroundHandler);
            } catch (CameraAccessException e) {
                e.printStackTrace();
            }
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice camera) {
        }

        @Override
        public void onError(@NonNull CameraDevice camera, int error) {
        }

    };


    private final CameraCaptureSession.StateCallback
            cameraCaptureSessionStateCallback = new CameraCaptureSession.StateCallback() {

        @Override
        public void onConfigured(@NonNull CameraCaptureSession session) {
            mPreviewSession = session;
        }

        @Override
        public void onConfigureFailed(@NonNull CameraCaptureSession session) {
        }

        @Override
        public void onReady(@NonNull CameraCaptureSession session) {
            super.onReady(session);
            try {
                CaptureRequest.Builder builder = mCameraDevice.createCaptureRequest(
                        CameraDevice.TEMPLATE_RECORD);
                builder.addTarget(mMediaRecorder.getSurface());
                builder.set(CaptureRequest.CONTROL_AF_MODE, mSettings.autoFocus.param);
                session.setRepeatingRequest(builder.build(), captureCallback, mBackgroundHandler);
                mTimestampStart = System.currentTimeMillis() / 1e3;
                mMediaRecorder.start();
            } catch (CameraAccessException e) {
                e.printStackTrace();
            }
        }

    };

    private final CameraCaptureSession.CaptureCallback
            captureCallback = new CameraCaptureSession.CaptureCallback() {

        @Override
        public void onCaptureCompleted(@NonNull CameraCaptureSession session,
                                       @NonNull CaptureRequest request,
                                       @NonNull TotalCaptureResult result) {
            if (mListener == null) {
                return;
            }

            double systemTimestamp = System.currentTimeMillis() / 1e3d - mRecordTimes.startTime;
            CaptureResult frame = mPhysicalCameraId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ?
                    result.getPhysicalCameraResults().get(mPhysicalCameraId) : result;
            long timestamp = frame.get(CaptureResult.SENSOR_TIMESTAMP);
            double sensorTimestamp = timestamp / 1e9d - (mRealtimeTimestamps ?
                    mRecordTimes.startTime - mRecordTimes.bootTime : mRecordTimes.monotonicAtStart);
            Long exposure = frame.get(CaptureResult.SENSOR_EXPOSURE_TIME);
            Long skew = frame.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW);

            mListener.onNewValues(systemTimestamp, sensorTimestamp, new Object[]{
                    mVideoName, result.getFrameNumber(), timestamp,
                    exposure == null ? "NaN" : exposure, skew == null ? "NaN" : skew});
        }
    };

    @Override
    public boolean hasSettings() {
        return true;
    }

    @Override
    public Settings getDefaultSettings() {
        return Settings.DEFAULT;
    }

    @Override
    public boolean mustRunOnUiThread() {
        return false;
    }

    @Override
    public List<Log.IniRecord> getExtraIniRecords(Context context) {
        ArrayList<Log.IniRecord> iniRecords = new ArrayList<>();
        iniRecords.add(new Log.IniRecord("Camera", "VideoOffset", mTimestampStart - mRecordTimes.startTime));
        iniRecords.add(new Log.IniRecord("Camera", "TimestampSource", mRealtimeTimestamps ? "REALTIME" : "UNKNOWN"));
        iniRecords.add(new Log.IniRecord("Camera", "CameraId", mCameraId));
        if (mPhysicalCameraId != null) {
            iniRecords.add(new Log.IniRecord("Camera", "PhysicalCameraId", mPhysicalCameraId));
        }
        return iniRecords;
    }

    private static String getDefaultCameraId(CameraManager manager) throws CameraAccessException {
        String[] ids = manager.getCameraIdList();
        for (String id : ids) {
            Integer facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraMetadata.LENS_FACING_BACK) {
                return id;
            }
        }
        return ids[0];
    }

    /**
     * Cameras the device exposes, with the physical lenses behind each logical camera
     */
    public static List<CameraChoice> getCameraChoices(Context context) {
        CameraManager manager = context.getSystemService(CameraManager.class);
        List<CameraChoice> choices = new ArrayList<>();
        try {
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics characteristics = manager.getCameraCharacteristics(id);
                String name = facingName(characteristics) + " " + id;
                choices.add(new CameraChoice(id, null, name + focalLength(characteristics)));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    for (String physicalId : characteristics.getPhysicalCameraIds()) {
                        choices.add(new CameraChoice(id, physicalId, name + " · lens " + physicalId +
                                focalLength(manager.getCameraCharacteristics(physicalId))));
                    }
                }
            }
        } catch (CameraAccessException e) {
            e.printStackTrace();
        }
        return choices;
    }

    private static String facingName(CameraCharacteristics characteristics) {
        Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
        if (facing == null) {
            return "Camera";
        }
        switch (facing) {
            case CameraMetadata.LENS_FACING_FRONT:
                return "Front";
            case CameraMetadata.LENS_FACING_BACK:
                return "Back";
            default:
                return "External";
        }
    }

    private static String focalLength(CameraCharacteristics characteristics) {
        float[] focalLengths = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        if (focalLengths == null || focalLengths.length == 0) {
            return "";
        }
        return String.format(Locale.US, " (%.1f mm)", focalLengths[0]);
    }

    public static class CameraChoice {

        public final String cameraId;
        public final String physicalCameraId;
        private final String mLabel;

        CameraChoice(String cameraId, String physicalCameraId, String label) {
            this.cameraId = cameraId;
            this.physicalCameraId = physicalCameraId;
            mLabel = label;
        }

        public boolean matches(Settings settings) {
            return cameraId.equals(settings.cameraId) &&
                    Objects.equals(physicalCameraId, settings.physicalCameraId);
        }

        @Override
        public String toString() {
            return mLabel;
        }
    }

    public enum OutputQuality {
        Q_CIF(QUALITY_CIF, "CIF"),
        Q_480P(QUALITY_480P, "480P"),
        Q_720P(QUALITY_720P, "720P"),
        Q_1080P(QUALITY_1080P, "1080P");

        private int profile;
        private String name;

        OutputQuality(int profile, String name) {
            this.profile = profile;
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public enum AutoFocus {
        AF_OFF(CaptureRequest.CONTROL_AF_MODE_OFF, "Off"),
        AF_CONTINUOUS(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO, "Continuous");

        private int param;
        private String name;

        AutoFocus(int param, String name) {
            this.param = param;
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }


    public static class Settings extends Sensor.Settings {

        public String cameraId;
        public String physicalCameraId;
        public OutputQuality outputQuality;
        public AutoFocus autoFocus;
        public boolean muteAudio;

        public static Settings DEFAULT = new Settings(null, null,
                OutputQuality.Q_480P, AutoFocus.AF_CONTINUOUS, false);

        public Settings(String cameraId, String physicalCameraId, OutputQuality outputQuality,
                        AutoFocus autoFocus, boolean muteAudio) {
            this.cameraId = cameraId;
            this.physicalCameraId = physicalCameraId;
            this.outputQuality = outputQuality;
            this.autoFocus = autoFocus;
            this.muteAudio = muteAudio;
        }

        @Override
        public String toString() {
            return "Settings{" +
                    "cameraId=" + cameraId +
                    ", physicalCameraId=" + physicalCameraId +
                    ", outputQuality=" + outputQuality +
                    ", autoFocus=" + autoFocus +
                    ", muteAudio=" + muteAudio +
                    '}';
        }
    }
}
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import fr.inria.tyrex.senslogs.Application;
import fr.inria.tyrex.senslogs.R;
import fr.inria.tyrex.senslogs.model.FieldsWritableObject;
import fr.inria.tyrex.senslogs.model.log.Log;

import static android.media.CamcorderProfile.QUALITY_1080P;
import static android.media.CamcorderProfile.QUALITY_480P;
import static android.media.CamcorderProfile.QUALITY_720P;
import static android.media.CamcorderProfile.QUALITY_CIF;

/**
 * Video Recorder, one video per selected camera or lens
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


    transient private CameraManager mCameraManager;
    transient private List<Device> mDevices;
    transient private List<Log.IniRecord> mStreamsIniRecords;


    /*
     * Settings
     */
    transient private Settings mSettings;
    transient private List<String> mVideoPaths;
    transient private double mTimestampStart;
    transient private Log.RecordTimes mRecordTimes;


    /**
     * Timestamps of the frames sent to the videos, written next to them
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
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY);
    }

    @Override
    public String[] getRequiredPermissions(Sensor.Settings settings) {
        if (settings instanceof Settings && ((Settings) settings).muteAudio) {
            return new String[]{Manifest.permission.CAMERA};
        }
        return new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO};
    }

    /**
     * Video file names, without extension, one per lens to record
     */
    public List<String> getVideoNames(Context context, Sensor.Settings settings) {
        List<Lens> lenses = (settings instanceof Settings ? (Settings) settings : getDefaultSettings())
                .resolveLenses(context.getSystemService(CameraManager.class));
        String base = getStorageFileName(context);
        List<String> names = new ArrayList<>();
        for (Lens lens : lenses) {
            names.add(lenses.size() == 1 ? base : base + "-" + lens.cameraId +
                    (lens.physicalCameraId == null ? "" : "-" + lens.physicalCameraId));
        }
        return names;
    }

    public void setVideoPaths(List<String> videoPaths) {
        mVideoPaths = videoPaths;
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
        mTimestampStart = 0;

        if (mVideoPaths == null) {
            throw new RuntimeException("Video paths are not set");
        }

        mBackgroundThread = new HandlerThread(CAMERA_THREAD);
        mBackgroundThread.start();
        mBackgroundHandler = new Handler(mBackgroundThread.getLooper());

        List<Lens> lenses = mSettings.resolveLenses(mCameraManager);
        Map<String, Device> devices = new LinkedHashMap<>();
        try {
            boolean audio = !mSettings.muteAudio;
            for (int i = 0; i < lenses.size(); i++) {
                Lens lens = lenses.get(i);
                if (!CamcorderProfile.hasProfile(Integer.parseInt(lens.cameraId), mSettings.outputQuality.profile)) {
                    android.util.Log.e(Application.LOG_TAG, "Camera " + lens.cameraId + " cannot record " +
                            mSettings.outputQuality + ", nothing recorded from " + lens);
                    continue;
                }
                Device device = devices.get(lens.cameraId);
                if (device == null) {
                    device = new Device(lens.cameraId);
                    devices.put(lens.cameraId, device);
                }
                // A single microphone: only the first video gets the sound.
                device.streams.add(new Stream(lens, mVideoPaths.get(i), audio));
                audio = false;
            }
            mDevices = new ArrayList<>(devices.values());
            mStreamsIniRecords = new ArrayList<>();
            for (Device device : mDevices) {
                for (Stream stream : device.streams) {
                    mStreamsIniRecords.add(new Log.IniRecord("Camera", stream.videoName,
                            stream.lens + (stream.realtimeTimestamps ? " REALTIME" : " UNKNOWN")));
                }
            }
            for (Device device : mDevices) {
                mCameraManager.openCamera(device.cameraId, device.stateCallback, mBackgroundHandler);
            }
        } catch (IOException | CameraAccessException | SecurityException e) {
            e.printStackTrace();
        }
    }


    /**
     * Stop the camera recording process
     */
    @Override
    public void stop(Context context) {

        if (mDevices != null) {
            // All cameras stop before any video is finalized, or videos get frames with no timestamp.
            for (Device device : mDevices) {
                device.close();
            }
            for (Device device : mDevices) {
                for (Stream stream : device.streams) {
                    stream.release();
                }
            }
            mDevices = null;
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


    /**
     * One video: a lens and the recorder its frames go to
     */
    private class Stream {

        final Lens lens;
        final String videoName;
        final MediaRecorder recorder;
        final boolean realtimeTimestamps;

        Stream(Lens lens, String videoPath, boolean audio) throws IOException, CameraAccessException {
            this.lens = lens;
            videoName = new File(videoPath).getName();

            CameraCharacteristics characteristics = mCameraManager.getCameraCharacteristics(
                    lens.physicalCameraId == null ? lens.cameraId : lens.physicalCameraId);
            Integer sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            Integer timestampSource = characteristics.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
            realtimeTimestamps = timestampSource != null &&
                    timestampSource == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME;

            CamcorderProfile profile = CamcorderProfile.get(Integer.parseInt(lens.cameraId),
                    mSettings.outputQuality.profile);

            recorder = new MediaRecorder();
            if (audio) {
                recorder.setAudioSource(MediaRecorder.AudioSource.UNPROCESSED);
            }
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(profile.fileFormat);
            recorder.setVideoFrameRate(profile.videoFrameRate);
            recorder.setVideoSize(profile.videoFrameWidth, profile.videoFrameHeight);
            recorder.setVideoEncodingBitRate(profile.videoBitRate);
            recorder.setVideoEncoder(profile.videoCodec);
            if (audio) {
                recorder.setAudioEncodingBitRate(profile.audioBitRate);
                recorder.setAudioChannels(profile.audioChannels);
                recorder.setAudioSamplingRate(profile.audioSampleRate);
                recorder.setAudioEncoder(profile.audioCodec);
            }
            recorder.setOutputFile(videoPath);
            recorder.setOrientationHint(sensorOrientation == null ? 0 : sensorOrientation);
            recorder.prepare();
        }

        OutputConfiguration getOutputConfiguration() {
            OutputConfiguration output = new OutputConfiguration(recorder.getSurface());
            if (lens.physicalCameraId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                output.setPhysicalCameraId(lens.physicalCameraId);
            }
            return output;
        }

        CaptureResult getResult(TotalCaptureResult result) {
            if (lens.physicalCameraId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return result.getPhysicalCameraResults().get(lens.physicalCameraId);
            }
            return result;
        }

        void release() {
            recorder.stop();
            recorder.reset();
            recorder.release();
        }
    }


    /**
     * A logical camera, opened once for all its lenses to record
     */
    private class Device {

        final String cameraId;
        final List<Stream> streams = new ArrayList<>();
        CameraDevice camera;
        CameraCaptureSession session;

        Device(String cameraId) {
            this.cameraId = cameraId;
        }

        void close() {
            if (session != null) {
                session.close();
                session = null;
            }
            if (camera != null) {
                camera.close();
                camera = null;
            }
        }

        final CameraDevice.StateCallback stateCallback = new CameraDevice.StateCallback() {

            @Override
            public void onOpened(@NonNull CameraDevice cameraDevice) {
                camera = cameraDevice;
                List<OutputConfiguration> outputs = new ArrayList<>();
                for (Stream stream : streams) {
                    outputs.add(stream.getOutputConfiguration());
                }
                try {
                    cameraDevice.createCaptureSessionByOutputConfigurations(outputs,
                            sessionStateCallback, mBackgroundHandler);
                } catch (CameraAccessException e) {
                    e.printStackTrace();
                }
            }

            @Override
            public void onDisconnected(@NonNull CameraDevice cameraDevice) {
                android.util.Log.w(Application.LOG_TAG, "Camera " + cameraId + " disconnected");
            }

            @Override
            public void onError(@NonNull CameraDevice cameraDevice, int error) {
                android.util.Log.e(Application.LOG_TAG, "Camera " + cameraId + " error " + error);
            }
        };

        final CameraCaptureSession.StateCallback sessionStateCallback = new CameraCaptureSession.StateCallback() {

            @Override
            public void onConfigured(@NonNull CameraCaptureSession captureSession) {
                session = captureSession;
            }

            @Override
            public void onConfigureFailed(@NonNull CameraCaptureSession captureSession) {
                android.util.Log.e(Application.LOG_TAG, "Camera " + cameraId +
                        " cannot record these lenses together");
            }

            @Override
            public void onReady(@NonNull CameraCaptureSession captureSession) {
                super.onReady(captureSession);
                try {
                    CaptureRequest.Builder builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                    for (Stream stream : streams) {
                        builder.addTarget(stream.recorder.getSurface());
                    }
                    builder.set(CaptureRequest.CONTROL_AF_MODE, mSettings.autoFocus.param);
                    captureSession.setRepeatingRequest(builder.build(), captureCallback, mBackgroundHandler);
                    mTimestampStart = System.currentTimeMillis() / 1e3;
                    for (Stream stream : streams) {
                        stream.recorder.start();
                    }
                } catch (CameraAccessException e) {
                    e.printStackTrace();
                }
            }
        };

        final CameraCaptureSession.CaptureCallback captureCallback = new CameraCaptureSession.CaptureCallback() {

            @Override
            public void onCaptureCompleted(@NonNull CameraCaptureSession captureSession,
                                           @NonNull CaptureRequest request,
                                           @NonNull TotalCaptureResult result) {
                if (mListener == null) {
                    return;
                }

                double systemTimestamp = System.currentTimeMillis() / 1e3d - mRecordTimes.startTime;
                for (Stream stream : streams) {
                    CaptureResult frame = stream.getResult(result);
                    long timestamp = frame.get(CaptureResult.SENSOR_TIMESTAMP);
                    double sensorTimestamp = timestamp / 1e9d - (stream.realtimeTimestamps ?
                            mRecordTimes.startTime - mRecordTimes.bootTime : mRecordTimes.monotonicAtStart);
                    Long exposure = frame.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                    Long skew = frame.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW);

                    mListener.onNewValues(systemTimestamp, sensorTimestamp, new Object[]{
                            stream.videoName, result.getFrameNumber(), timestamp,
                            exposure == null ? "NaN" : exposure, skew == null ? "NaN" : skew});
                }
            }
        };
    }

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
        if (mTimestampStart > 0) {
            iniRecords.add(new Log.IniRecord("Camera", "VideoOffset", mTimestampStart - mRecordTimes.startTime));
        }
        if (mStreamsIniRecords != null) {
            iniRecords.addAll(mStreamsIniRecords);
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
     * Whether the device can record these lenses at the same time: several logical cameras need
     * to be listed together by {@link CameraManager#getConcurrentCameraIds()}
     */
    public static boolean canRecordTogether(Context context, List<Lens> lenses) {
        Set<String> cameraIds = new HashSet<>();
        for (Lens lens : lenses) {
            cameraIds.add(lens.cameraId);
        }
        if (cameraIds.size() <= 1) {
            return true;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return false;
        }
        try {
            for (Set<String> combination : context.getSystemService(CameraManager.class).getConcurrentCameraIds()) {
                if (combination.containsAll(cameraIds)) {
                    return true;
                }
            }
        } catch (CameraAccessException e) {
            e.printStackTrace();
        }
        return false;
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
                choices.add(new CameraChoice(new Lens(id, null), name + focalLength(characteristics)));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    for (String physicalId : characteristics.getPhysicalCameraIds()) {
                        choices.add(new CameraChoice(new Lens(id, physicalId), name + " · lens " +
                                physicalId + focalLength(manager.getCameraCharacteristics(physicalId))));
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

    /**
     * A logical camera, or one of the physical lenses behind it
     */
    public static class Lens {

        public final String cameraId;
        public final String physicalCameraId;

        public Lens(String cameraId, String physicalCameraId) {
            this.cameraId = cameraId;
            this.physicalCameraId = physicalCameraId;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Lens)) return false;
            Lens lens = (Lens) o;
            return cameraId.equals(lens.cameraId) && Objects.equals(physicalCameraId, lens.physicalCameraId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(cameraId, physicalCameraId);
        }

        @Override
        public String toString() {
            return physicalCameraId == null ? cameraId : cameraId + "/" + physicalCameraId;
        }
    }

    public static class CameraChoice {

        public final Lens lens;
        private final String mLabel;

        CameraChoice(Lens lens, String label) {
            this.lens = lens;
            mLabel = label;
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

        public List<Lens> lenses;
        public OutputQuality outputQuality;
        public AutoFocus autoFocus;
        public boolean muteAudio;

        public static Settings DEFAULT = new Settings(Collections.emptyList(),
                OutputQuality.Q_480P, AutoFocus.AF_CONTINUOUS, false);

        public Settings(List<Lens> lenses, OutputQuality outputQuality, AutoFocus autoFocus,
                        boolean muteAudio) {
            this.lenses = lenses;
            this.outputQuality = outputQuality;
            this.autoFocus = autoFocus;
            this.muteAudio = muteAudio;
        }

        /**
         * The lenses to record; none selected, or settings saved by an older version, means the
         * first back camera
         */
        public List<Lens> resolveLenses(CameraManager manager) {
            if (lenses != null && !lenses.isEmpty()) {
                return lenses;
            }
            try {
                return Collections.singletonList(new Lens(getDefaultCameraId(manager), null));
            } catch (CameraAccessException e) {
                throw new RuntimeException(e);
            }
        }

        @Override
        public String toString() {
            return "Settings{" +
                    "lenses=" + lenses +
                    ", outputQuality=" + outputQuality +
                    ", autoFocus=" + autoFocus +
                    ", muteAudio=" + muteAudio +
                    '}';
        }
    }
}

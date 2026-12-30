package fr.inria.tyrex.senslogs.model.sensors;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.net.wifi.rtt.RangingRequest;
import android.net.wifi.rtt.RangingResult;
import android.net.wifi.rtt.RangingResultCallback;
import android.net.wifi.rtt.WifiRttManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;

import java.util.List;

import fr.inria.tyrex.senslogs.Application;
import fr.inria.tyrex.senslogs.R;
import fr.inria.tyrex.senslogs.model.FieldsWritableObject;
import fr.inria.tyrex.senslogs.model.log.Log;

/**
 * Wi-Fi round-trip time ranging to access points
 * https://developer.android.com/reference/android/net/wifi/rtt/RangingResult
 */
@RequiresApi(Build.VERSION_CODES.P)
public class WifiRttSensor extends Sensor implements FieldsWritableObject {

    private static final long SCAN_INTERVAL_MS = 30000;
    private static final long RETRY_DELAY_MS = 1000;
    private static final long WATCHDOG_DELAY_MS = 5000;

    transient private static WifiRttSensor instance;
    transient private double mStartTime;
    transient private double mStartTimeMinusBoot;
    transient private WifiManager mWifiManager;
    transient private WifiRttManager mRttManager;
    transient private boolean mOneSided;
    transient private boolean mRunning;
    transient private int mRequestId;
    transient private final Handler mHandler = new Handler(Looper.getMainLooper());

    public static WifiRttSensor getInstance() {
        if (instance == null) {
            instance = new WifiRttSensor();
        }
        return instance;
    }

    private WifiRttSensor() {
        super(TYPE_WIFI_RTT, Category.RADIO);
    }

    @Override
    public String getName() {
        return "Wifi RTT";
    }

    @Override
    public String getStringType() {
        return null;
    }

    @Override
    public String getStorageFileName(Context context) {
        return context.getString(R.string.file_name_wifi_rtt);
    }

    @Override
    public String getFieldsDescription(Resources res) {
        return res.getString(R.string.description_wifi_rtt);
    }

    @Override
    public String[] getFields(Resources resources) {
        return resources.getStringArray(R.array.fields_wifi_rtt);
    }

    @Override
    public String getWebPage(Resources res) {
        return res.getString(R.string.webpage_wifi_rtt);
    }

    @Override
    public boolean exists(Context context) {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI_RTT);
    }

    @Override
    public String[] getRequiredPermissions(Sensor.Settings settings) {
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    @Override
    public void start(Context context, Settings settings, Log.RecordTimes recordTimes) {

        if (!checkPermission(context)) {
            return;
        }

        mRttManager = context.getSystemService(WifiRttManager.class);
        if (!mRttManager.isAvailable()) {
            android.util.Log.w(Application.LOG_TAG, "Wi-Fi RTT is unavailable, nothing to range");
            return;
        }

        mWifiManager = context.getSystemService(WifiManager.class);
        // Android 12 and 13 can request one-sided ranging but cannot tell whether the chip supports it.
        mOneSided = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ?
                mRttManager.getRttCharacteristics().getBoolean(WifiRttManager.CHARACTERISTICS_KEY_BOOLEAN_ONE_SIDED_RTT) :
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        mStartTime = recordTimes.startTime;
        mStartTimeMinusBoot = recordTimes.startTime - recordTimes.bootTime;

        mRunning = true;
        mHandler.post(mScan);
        mHandler.post(mRange);
    }

    @Override
    public void stop(Context context) {
        mRunning = false;
        mHandler.removeCallbacks(mScan);
        mHandler.removeCallbacks(mRange);
        mHandler.removeCallbacks(mWatchdog);
    }

    @Override
    public boolean hasSettings() {
        return false;
    }

    transient private final Runnable mScan = new Runnable() {
        @Override
        public void run() {
            mWifiManager.startScan();
            mHandler.postDelayed(this, SCAN_INTERVAL_MS);
        }
    };

    transient private final Runnable mRange = new Runnable() {
        @SuppressLint("MissingPermission")
        @Override
        public void run() {
            if (!mRunning) {
                return;
            }

            List<ScanResult> accessPoints = mWifiManager.getScanResults();
            accessPoints.sort((a, b) -> b.level - a.level);

            RangingRequest.Builder request = new RangingRequest.Builder();
            int peers = 0;
            for (ScanResult ap : accessPoints) {
                if (peers == RangingRequest.getMaxPeers()) {
                    break;
                }
                if (isResponder(ap)) {
                    request.addAccessPoint(ap);
                } else if (mOneSided) {
                    request.addNon80211mcCapableAccessPoint(ap);
                } else {
                    continue;
                }
                peers++;
            }

            if (peers == 0) {
                mHandler.postDelayed(this, RETRY_DELAY_MS);
                return;
            }
            mHandler.postDelayed(mWatchdog, WATCHDOG_DELAY_MS);
            mRttManager.startRanging(request.build(), mHandler::post, new Callback(++mRequestId));
        }
    };

    // Android 17 can drop a ranging request without ever calling back, which would stall the loop.
    transient private final Runnable mWatchdog = new Runnable() {
        @Override
        public void run() {
            android.util.Log.w(Application.LOG_TAG, "Wi-Fi RTT ranging got no answer, requesting again");
            mRequestId++;
            mHandler.post(mRange);
        }
    };

    private class Callback extends RangingResultCallback {

        private final int mId;

        Callback(int id) {
            mId = id;
        }

        private boolean isCurrent() {
            if (mId != mRequestId) {
                return false;
            }
            mHandler.removeCallbacks(mWatchdog);
            return true;
        }

        @Override
        public void onRangingFailure(int code) {
            android.util.Log.w(Application.LOG_TAG, "Wi-Fi RTT ranging failed: " + code);
            if (isCurrent()) {
                mHandler.postDelayed(mRange, RETRY_DELAY_MS);
            }
        }

        @Override
        public void onRangingResults(@NonNull List<RangingResult> results) {
            double systemTimestamp = System.currentTimeMillis() / 1e3d - mStartTime;

            if (mListener != null) {
                for (RangingResult result : results) {
                    boolean success = result.getStatus() == RangingResult.STATUS_SUCCESS;
                    double sensorTimestamp = success ?
                            result.getRangingTimestampMillis() / 1e3d - mStartTimeMinusBoot :
                            systemTimestamp;
                    mListener.onNewValues(systemTimestamp, sensorTimestamp,
                            success ? values(result) : failure(result));
                }
            }
            if (isCurrent()) {
                mHandler.post(mRange);
            }
        }
    }

    private static boolean isResponder(ScanResult ap) {
        return ap.is80211mcResponder() ||
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && ap.is80211azNtbResponder();
    }

    private static Object[] values(RangingResult r) {
        return new Object[]{
                r.getMacAddress(),
                r.getStatus(),
                r.getDistanceMm(),
                r.getNumSuccessfulMeasurements() >= 2 ? (Object) r.getDistanceStdDevMm() : Double.NaN,
                r.getRssi(),
                r.getNumAttemptedMeasurements(),
                r.getNumSuccessfulMeasurements(),
                protocol(r)
        };
    }

    private static Object[] failure(RangingResult r) {
        return new Object[]{r.getMacAddress(), r.getStatus(),
                Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, "NaN"};
    }

    private static String protocol(RangingResult r) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || r.is80211mcMeasurement()) {
            return "mc";
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && r.is80211azNtbMeasurement()) {
            return "az";
        }
        return "one-sided";
    }
}

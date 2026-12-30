package fr.inria.tyrex.senslogs.model.sensors;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Resources;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import fr.inria.tyrex.senslogs.R;
import fr.inria.tyrex.senslogs.model.FieldsWritableObject;
import fr.inria.tyrex.senslogs.model.log.Log;

/**
 * Wifi Sensor provides wifi signals strength, ssid, bssid... on each channels
 * http://developer.android.com/reference/android/net/wifi/WifiManager.html
 */
public class WifiSensor extends Sensor implements FieldsWritableObject {

    transient private WifiScanReceiver mWifiScanReceiver = null;

    transient private static WifiSensor instance;
    transient private double mStartTime;
    transient private double mStartTimeMinusBoot;

    transient private long mTimeStartScan;
    transient private final Handler mRescanHandler = new Handler(Looper.getMainLooper());
    transient private Runnable mRescanRunnable;

    public static WifiSensor getInstance() {
        if (instance == null) {
            instance = new WifiSensor();
        }
        return instance;
    }

    private WifiSensor() {
        super(TYPE_WIFI, Category.RADIO);
    }

    @Override
    public String getName() {
        return "Wifi signals";
    }

    @Override
    public String getStringType() {
        return null;
    }

    @Override
    public String getStorageFileName(Context context) {
        return context.getString(R.string.file_name_wifi);
    }

    @Override
    public String getFieldsDescription(Resources res) {
        return res.getString(R.string.description_wifi);
    }

    @Override
    public String[] getFields(Resources resources) {
        return resources.getStringArray(R.array.fields_wifi);
    }

    @Override
    public String getWebPage(Resources res) {
        return res.getString(R.string.webpage_wifi);
    }

    @Override
    public boolean exists(Context context) {

        WifiManager wifiManager = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        return wifiManager != null;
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

        mWifiScanReceiver = new WifiScanReceiver();
        context.registerReceiver(mWifiScanReceiver, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));


        final WifiManager wifiManager = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        wifiManager.startScan();
        mTimeStartScan = System.currentTimeMillis();

        mStartTime = recordTimes.startTime;
        mStartTimeMinusBoot = recordTimes.startTime - recordTimes.bootTime;

        mRescanRunnable = new Runnable() {
            public void run() {
                mRescanHandler.postDelayed(this, 1000);

                if (System.currentTimeMillis() - mTimeStartScan > 6000) {
                    wifiManager.startScan();
                    mTimeStartScan = System.currentTimeMillis();
                }
            }
        };
        mRescanHandler.post(mRescanRunnable);
    }

    @Override
    public void stop(Context context) {

        if (!checkPermission(context)) {
            return;
        }

        mRescanHandler.removeCallbacks(mRescanRunnable);
        context.unregisterReceiver(mWifiScanReceiver);
        mWifiScanReceiver = null;
    }

    @Override
    public boolean hasSettings() {
        return false;
    }

    private class WifiScanReceiver extends BroadcastReceiver {

        @SuppressLint("MissingPermission")
        public void onReceive(Context c, Intent intent) {
            // Throttled scans broadcast stale cached results; rescanning on them loops.
            if (!intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)) {
                return;
            }

            double systemTimestamp = System.currentTimeMillis() / 1e3d - mStartTime;

            final WifiManager wifiManager = (WifiManager) c.getSystemService(Context.WIFI_SERVICE);
            if (mWifiScanReceiver != null) {
                wifiManager.startScan();
                mTimeStartScan = System.currentTimeMillis();
            }

            if (mListener == null) {
                return;
            }


            for (ScanResult scan : wifiManager.getScanResults()) {

                double diffTime = scan.timestamp / 1e6d - mStartTimeMinusBoot;

                mListener.onNewValues(systemTimestamp, diffTime,
                        new Object[]{scan.BSSID, "\"" + scan.SSID + "\"",
                                scan.frequency, scan.level, scan.capabilities});
            }
        }
    }
}

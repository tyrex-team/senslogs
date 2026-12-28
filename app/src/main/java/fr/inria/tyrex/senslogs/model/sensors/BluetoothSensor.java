package fr.inria.tyrex.senslogs.model.sensors;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.os.Build;

import fr.inria.tyrex.senslogs.Application;
import fr.inria.tyrex.senslogs.R;
import fr.inria.tyrex.senslogs.model.FieldsWritableObject;
import fr.inria.tyrex.senslogs.model.log.Log;

/**
 * Bluetooth Low Energy advertisements
 * https://developer.android.com/reference/android/bluetooth/le/ScanResult
 */
public class BluetoothSensor extends Sensor implements FieldsWritableObject {

    transient private static BluetoothSensor instance;
    transient private double mStartTime;
    transient private double mStartTimeMinusBoot;
    transient private BluetoothLeScanner mScanner;

    public static BluetoothSensor getInstance() {
        if (instance == null) {
            instance = new BluetoothSensor();
        }
        return instance;
    }

    private BluetoothSensor() {
        super(TYPE_BLUETOOTH, Category.RADIO);
    }


    @Override
    public String getName() {
        return "Bluetooth signals";
    }

    @Override
    public String getStringType() {
        return null;
    }

    @Override
    public String getStorageFileName(Context context) {
        return context.getString(R.string.file_name_bluetooth);
    }

    @Override
    public String getFieldsDescription(Resources res) {
        return res.getString(R.string.description_bluetooth);
    }

    @Override
    public String[] getFields(Resources resources) {
        return resources.getStringArray(R.array.fields_bluetooth);
    }

    @Override
    public String getWebPage(Resources res) {
        return res.getString(R.string.webpage_bluetooth);
    }

    @Override
    public boolean exists(Context context) {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
    }

    @Override
    public String[] getRequiredPermissions(Sensor.Settings settings) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{Manifest.permission.BLUETOOTH_SCAN};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    @SuppressLint("MissingPermission")
    @Override
    public void start(Context context, Settings settings, Log.RecordTimes recordTimes) {

        if (!checkPermission(context)) {
            return;
        }

        BluetoothAdapter adapter = context.getSystemService(BluetoothManager.class).getAdapter();
        mScanner = adapter.getBluetoothLeScanner();
        if (mScanner == null) {
            android.util.Log.w(Application.LOG_TAG, "Bluetooth is off, nothing to scan");
            return;
        }

        mStartTime = recordTimes.startTime;
        mStartTimeMinusBoot = recordTimes.startTime - recordTimes.bootTime;

        ScanSettings.Builder scanSettings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY);
        if (adapter.isLeExtendedAdvertisingSupported()) {
            scanSettings.setLegacy(false);
        }
        mScanner.startScan(null, scanSettings.build(), mScanCallback);
    }

    @SuppressLint("MissingPermission")
    @Override
    public void stop(Context context) {

        if (mScanner == null || !checkPermission(context)) {
            return;
        }

        mScanner.stopScan(mScanCallback);
        mScanner = null;
    }

    @Override
    public boolean hasSettings() {
        return false;
    }

    transient private final ScanCallback mScanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            double systemTimestamp = System.currentTimeMillis() / 1e3d - mStartTime;

            if (mListener == null) {
                return;
            }

            ScanRecord record = result.getScanRecord();
            mListener.onNewValues(systemTimestamp,
                    result.getTimestampNanos() / 1e9d - mStartTimeMinusBoot,
                    new Object[]{result.getDevice().getAddress(), result.getRssi(),
                            result.getTxPower(), record == null ? "-" : toHex(record.getBytes())});
        }

        @Override
        public void onScanFailed(int errorCode) {
            android.util.Log.e(Application.LOG_TAG, "Bluetooth scan failed: " + errorCode);
        }
    };

    private static String toHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            hex.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
        }
        return hex.toString();
    }
}

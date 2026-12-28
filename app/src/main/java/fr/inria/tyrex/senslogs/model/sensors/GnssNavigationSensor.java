package fr.inria.tyrex.senslogs.model.sensors;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.location.GnssNavigationMessage;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import fr.inria.tyrex.senslogs.R;
import fr.inria.tyrex.senslogs.model.FieldsWritableObject;
import fr.inria.tyrex.senslogs.model.log.Log;

/**
 * GNSS navigation messages broadcast by the satellites
 * https://developer.android.com/reference/android/location/GnssNavigationMessage
 */
public class GnssNavigationSensor extends Sensor implements FieldsWritableObject {

    transient private static GnssNavigationSensor instance;
    transient private double mStartTime;

    public static GnssNavigationSensor getInstance() {
        if (instance == null) {
            instance = new GnssNavigationSensor();
        }
        return instance;
    }

    private GnssNavigationSensor() {
        super(TYPE_GNSS_NAVIGATION, Category.RADIO);
    }

    @Override
    public String getName() {
        return "GNSS navigation messages";
    }

    @Override
    public String getStringType() {
        return null;
    }

    @Override
    public String getStorageFileName(Context context) {
        return context.getString(R.string.file_name_gnss_navigation);
    }

    @Override
    public String getFieldsDescription(Resources res) {
        return res.getString(R.string.description_gnss_navigation);
    }

    @Override
    public String[] getFields(Resources resources) {
        return resources.getStringArray(R.array.fields_gnss_navigation);
    }

    @Override
    public String getWebPage(Resources res) {
        return res.getString(R.string.webpage_gnss_navigation);
    }

    @Override
    public boolean exists(Context context) {
        return context.getSystemService(LocationManager.class).getAllProviders()
                .contains(LocationManager.GPS_PROVIDER);
    }

    @Override
    public String[] getRequiredPermissions(Sensor.Settings settings) {
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    @SuppressLint("MissingPermission")
    @Override
    public void start(Context context, Settings settings, Log.RecordTimes recordTimes) {

        if (!checkPermission(context)) {
            return;
        }

        mStartTime = recordTimes.startTime;

        LocationManager locationManager = context.getSystemService(LocationManager.class);
        // Navigation messages only flow while the GNSS engine is on.
        locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0, 0, mLocationListener);
        locationManager.registerGnssNavigationMessageCallback(mNavigationCallback,
                new Handler(Looper.getMainLooper()));
    }

    @SuppressLint("MissingPermission")
    @Override
    public void stop(Context context) {

        if (!checkPermission(context)) {
            return;
        }

        LocationManager locationManager = context.getSystemService(LocationManager.class);
        locationManager.unregisterGnssNavigationMessageCallback(mNavigationCallback);
        locationManager.removeUpdates(mLocationListener);
    }

    @Override
    public boolean hasSettings() {
        return false;
    }

    @Override
    public boolean mustRunOnUiThread() {
        return true;
    }

    // Android 10 and below have no default methods on LocationListener.
    transient private final LocationListener mLocationListener = new LocationListener() {
        @Override
        public void onLocationChanged(Location location) {
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {
        }

        @Override
        public void onProviderEnabled(String provider) {
        }

        @Override
        public void onProviderDisabled(String provider) {
        }
    };

    transient private final GnssNavigationMessage.Callback mNavigationCallback =
            new GnssNavigationMessage.Callback() {
                @Override
                public void onGnssNavigationMessageReceived(GnssNavigationMessage message) {
                    double systemTimestamp = System.currentTimeMillis() / 1e3d - mStartTime;

                    if (mListener == null) {
                        return;
                    }

                    mListener.onNewValues(systemTimestamp, systemTimestamp, new Object[]{
                            message.getSvid(),
                            String.format("0x%04x", message.getType()),
                            message.getStatus(),
                            message.getMessageId(),
                            message.getSubmessageId(),
                            toHex(message.getData())
                    });
                }
            };
}

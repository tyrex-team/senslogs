package fr.inria.tyrex.senslogs.model.sensors;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.location.GnssClock;
import android.location.GnssMeasurement;
import android.location.GnssMeasurementRequest;
import android.location.GnssMeasurementsEvent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import fr.inria.tyrex.senslogs.R;
import fr.inria.tyrex.senslogs.model.FieldsWritableObject;
import fr.inria.tyrex.senslogs.model.log.Log;

/**
 * Raw GNSS measurements, one line per satellite signal
 * https://developer.android.com/reference/android/location/GnssMeasurement
 */
public class GnssMeasurementsSensor extends Sensor implements FieldsWritableObject {

    transient private static GnssMeasurementsSensor instance;
    transient private double mStartTime;
    transient private double mStartTimeMinusBoot;

    public static GnssMeasurementsSensor getInstance() {
        if (instance == null) {
            instance = new GnssMeasurementsSensor();
        }
        return instance;
    }

    private GnssMeasurementsSensor() {
        super(TYPE_GNSS_MEASUREMENTS, Category.RADIO);
    }

    @Override
    public String getName() {
        return "GNSS raw measurements";
    }

    @Override
    public String getStringType() {
        return null;
    }

    @Override
    public String getStorageFileName(Context context) {
        return context.getString(R.string.file_name_gnss_measurements);
    }

    @Override
    public String getFieldsDescription(Resources res) {
        return res.getString(R.string.description_gnss_measurements);
    }

    @Override
    public String[] getFields(Resources resources) {
        return resources.getStringArray(R.array.fields_gnss_measurements);
    }

    @Override
    public String getWebPage(Resources res) {
        return res.getString(R.string.webpage_gnss_measurements);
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
        mStartTimeMinusBoot = recordTimes.startTime - recordTimes.bootTime;

        LocationManager locationManager = context.getSystemService(LocationManager.class);
        // Measurements only flow while the GNSS engine is on.
        locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0, 0, mLocationListener);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            GnssMeasurementRequest request = new GnssMeasurementRequest.Builder()
                    .setFullTracking(true)
                    .build();
            locationManager.registerGnssMeasurementsCallback(request, context.getMainExecutor(),
                    mMeasurementsCallback);
        } else {
            locationManager.registerGnssMeasurementsCallback(mMeasurementsCallback,
                    new Handler(Looper.getMainLooper()));
        }
    }

    @SuppressLint("MissingPermission")
    @Override
    public void stop(Context context) {

        if (!checkPermission(context)) {
            return;
        }

        LocationManager locationManager = context.getSystemService(LocationManager.class);
        locationManager.unregisterGnssMeasurementsCallback(mMeasurementsCallback);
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

    transient private final GnssMeasurementsEvent.Callback mMeasurementsCallback =
            new GnssMeasurementsEvent.Callback() {
                @Override
                public void onGnssMeasurementsReceived(GnssMeasurementsEvent event) {
                    double systemTimestamp = System.currentTimeMillis() / 1e3d - mStartTime;

                    if (mListener == null) {
                        return;
                    }

                    GnssClock clock = event.getClock();
                    double sensorTimestamp = systemTimestamp;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && clock.hasElapsedRealtimeNanos()) {
                        sensorTimestamp = clock.getElapsedRealtimeNanos() / 1e9d - mStartTimeMinusBoot;
                    }

                    for (GnssMeasurement measurement : event.getMeasurements()) {
                        mListener.onNewValues(systemTimestamp, sensorTimestamp,
                                values(clock, measurement));
                    }
                }
            };

    private static Object[] values(GnssClock clock, GnssMeasurement m) {
        boolean r = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
        return new Object[]{
                clock.getTimeNanos(),
                clock.hasLeapSecond() ? (Object) clock.getLeapSecond() : Double.NaN,
                clock.hasTimeUncertaintyNanos() ? clock.getTimeUncertaintyNanos() : Double.NaN,
                clock.hasFullBiasNanos() ? (Object) clock.getFullBiasNanos() : Double.NaN,
                clock.hasBiasNanos() ? clock.getBiasNanos() : Double.NaN,
                clock.hasBiasUncertaintyNanos() ? clock.getBiasUncertaintyNanos() : Double.NaN,
                clock.hasDriftNanosPerSecond() ? clock.getDriftNanosPerSecond() : Double.NaN,
                clock.hasDriftUncertaintyNanosPerSecond() ? clock.getDriftUncertaintyNanosPerSecond() : Double.NaN,
                clock.getHardwareClockDiscontinuityCount(),
                m.getSvid(),
                m.getTimeOffsetNanos(),
                m.getState(),
                m.getReceivedSvTimeNanos(),
                m.getReceivedSvTimeUncertaintyNanos(),
                m.getCn0DbHz(),
                m.getPseudorangeRateMetersPerSecond(),
                m.getPseudorangeRateUncertaintyMetersPerSecond(),
                m.getAccumulatedDeltaRangeState(),
                m.getAccumulatedDeltaRangeMeters(),
                m.getAccumulatedDeltaRangeUncertaintyMeters(),
                m.hasCarrierFrequencyHz() ? m.getCarrierFrequencyHz() : Double.NaN,
                m.getMultipathIndicator(),
                m.hasSnrInDb() ? m.getSnrInDb() : Double.NaN,
                m.getConstellationType(),
                m.hasAutomaticGainControlLevelDb() ? m.getAutomaticGainControlLevelDb() : Double.NaN,
                r && m.hasBasebandCn0DbHz() ? m.getBasebandCn0DbHz() : Double.NaN,
                r && m.hasFullInterSignalBiasNanos() ? m.getFullInterSignalBiasNanos() : Double.NaN,
                r && m.hasFullInterSignalBiasUncertaintyNanos() ? m.getFullInterSignalBiasUncertaintyNanos() : Double.NaN,
                r && m.hasSatelliteInterSignalBiasNanos() ? m.getSatelliteInterSignalBiasNanos() : Double.NaN,
                r && m.hasSatelliteInterSignalBiasUncertaintyNanos() ? m.getSatelliteInterSignalBiasUncertaintyNanos() : Double.NaN,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && m.hasCodeType() ? m.getCodeType() : "NaN"
        };
    }
}

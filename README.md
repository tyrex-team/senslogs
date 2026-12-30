# Application

This Android application records values from several smartphone sensors:

- **IMU Raw**
  - Accelerometer
  - Gyroscope
  - Magnetic Field
  <br />
- **IMU Calibrated**
  - Accelerometer Calibrated
  - Gyroscope Calibrated
  - Magnetic Field Calibrated
  <br />
- **IMU Computed**
  - Game Rotation Vector
  - Geomagnetic Rotation Vector
  - Gravity
  - Linear Acceleration
  - Rotation Vector
  - Significant Motion
  - Step Counter
  - Step Detector
  - Heading
  <br />
- **Environment**
  - Ambient Temperature
  - Light
  - Pressure
  - Relative Humidity
  <br />
- **Radio**
  - Bluetooth Low Energy signals
  - GNSS raw measurements
  - GNSS navigation messages
  - NFC
  - NMEA data
  - Wifi signals
  - Wifi RTT (round-trip time ranging)
  <br />
- **Radio Computed**
  - GPS Location
  - Cell and Wifi Location
  - Passive Location
  <br />
- **Other**
  - Camera: one or several cameras and lenses at once, with a timestamp for every frame
  - Heart Rate
  - Proximity
  
and others available...

Most of data is stored in files using space separated values.  
This application has been designed for post-processing projects.

It requires Android 8.0 or newer. The APK is attached to each [release](https://github.com/tyrex-team/senslogs/releases).

# Academic

This application have been used within:

- A Comparative Analysis of Attitude Estimation for Pedestrian Navigation with Smartphones, IPIN'15 - [Paper](https://hal.inria.fr/hal-01194811) - [Website](http://tyrex.inria.fr/mobile/benchmarks-attitude/ipin15/index.html)
- On Attitude Estimation with Smartphones, PerCom'17 - [Paper](https://hal.inria.fr/hal-01376745) - [Website](http://tyrex.inria.fr/mobile/benchmarks-attitude/)
- Attitude Estimation for Indoor Navigation and Augmented Reality with Smartphones, PMCJ'18 - [Paper](https://hal.inria.fr/hal-01650142) - [Website](http://tyrex.inria.fr/mobile/benchmarks-attitude/)

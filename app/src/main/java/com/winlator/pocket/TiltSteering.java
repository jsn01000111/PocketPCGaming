package com.winlator.pocket;

import android.app.Activity;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;

import com.winlator.xserver.XKeycode;
import com.winlator.xserver.XServer;

/**
 * Turns the phone into a steering wheel for racing games: tilting presses the Left/Right arrow keys.
 * Old PC racing games only know digital keys, so a gentle tilt taps the key in short pulses
 * (more tilt = longer presses) and a full tilt holds it down. That gives smooth steering.
 */
public class TiltSteering implements SensorEventListener {
    private static final float DEAD_ZONE = 0.10f;   // about 6 degrees
    private static final float FULL_TILT = 0.45f;   // about 27 degrees
    private static final int TICK_MS = 20;

    private final Activity activity;
    private final XServer xServer;
    private final SensorManager sensorManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile float steering = 0;
    private float phase = 0;
    private XKeycode pressedKey = null;
    private boolean running = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            update();
            handler.postDelayed(this, TICK_MS);
        }
    };

    public TiltSteering(Activity activity, XServer xServer) {
        this.activity = activity;
        this.xServer = xServer;
        this.sensorManager = (SensorManager)activity.getSystemService(Context.SENSOR_SERVICE);
    }

    public static boolean isAvailable(Context context) {
        SensorManager manager = (SensorManager)context.getSystemService(Context.SENSOR_SERVICE);
        return manager != null && manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null;
    }

    public void start() {
        if (running || sensorManager == null) return;
        Sensor sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (sensor == null) return;
        running = true;
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
        handler.post(tick);
    }

    public void stop() {
        if (!running) return;
        running = false;
        sensorManager.unregisterListener(this);
        handler.removeCallbacks(tick);
        setPressedKey(null);
        steering = 0;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        // In landscape, turning the phone like a wheel moves gravity along the device's Y axis.
        float y = event.values[1] / SensorManager.GRAVITY_EARTH;
        int rotation = activity.getWindowManager().getDefaultDisplay().getRotation();
        float value = rotation == Surface.ROTATION_270 ? -y : y;
        // Light smoothing against hand shake.
        steering = steering * 0.6f + value * 0.4f;
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void update() {
        float amount = Math.abs(steering);
        if (amount < DEAD_ZONE) {
            phase = 0;
            setPressedKey(null);
            return;
        }

        float duty = Math.min(1f, (amount - DEAD_ZONE) / (FULL_TILT - DEAD_ZONE));
        XKeycode key = steering > 0 ? XKeycode.KEY_RIGHT : XKeycode.KEY_LEFT;
        phase += duty;
        if (phase >= 1f || duty >= 0.98f) {
            phase = Math.max(0, phase - 1f);
            setPressedKey(key);
        }
        else setPressedKey(null);
    }

    private void setPressedKey(XKeycode key) {
        if (pressedKey == key) return;
        if (pressedKey != null) xServer.injectKeyRelease(pressedKey);
        pressedKey = key;
        if (key != null) xServer.injectKeyPress(key);
    }
}

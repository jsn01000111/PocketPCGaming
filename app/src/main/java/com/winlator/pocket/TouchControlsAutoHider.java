package com.winlator.pocket;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;

import com.winlator.core.Callback;

/**
 * Tells when a physical gamepad or keyboard is connected, so the on-screen controls can step aside.
 * The controls profile stays active, so a controller still uses the profile's button mapping.
 */
public class TouchControlsAutoHider implements InputManager.InputDeviceListener {
    private final InputManager inputManager;
    private final Callback<Boolean> onPhysicalInputChanged;
    private Boolean lastState = null;

    public TouchControlsAutoHider(Context context, Callback<Boolean> onPhysicalInputChanged) {
        this.inputManager = (InputManager)context.getSystemService(Context.INPUT_SERVICE);
        this.onPhysicalInputChanged = onPhysicalInputChanged;
    }

    public void start() {
        if (inputManager == null) return;
        inputManager.registerInputDeviceListener(this, new Handler(Looper.getMainLooper()));
        check();
    }

    public void stop() {
        if (inputManager != null) inputManager.unregisterInputDeviceListener(this);
        lastState = null;
    }

    public static boolean hasPhysicalController() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device == null || device.isVirtual()) continue;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !device.isExternal()) continue;

            int sources = device.getSources();
            boolean isGamepad = (sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                                (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
            boolean isKeyboard = device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC &&
                                 (sources & InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD;
            if (isGamepad || isKeyboard) return true;
        }
        return false;
    }

    private void check() {
        boolean state = hasPhysicalController();
        if (lastState == null || lastState != state) {
            lastState = state;
            onPhysicalInputChanged.call(state);
        }
    }

    @Override
    public void onInputDeviceAdded(int deviceId) {
        check();
    }

    @Override
    public void onInputDeviceRemoved(int deviceId) {
        check();
    }

    @Override
    public void onInputDeviceChanged(int deviceId) {
        check();
    }
}

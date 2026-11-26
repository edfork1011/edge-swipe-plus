package android.hardware.input;

import android.view.InputEvent;
import android.view.InputMonitor;

public final class InputManagerGlobal {
    public static InputManagerGlobal getInstance() {
        throw new UnsupportedOperationException("Stub!");
    }

    public InputMonitor monitorGestureInput(String name, int displayId) {
        throw new UnsupportedOperationException("Stub!");
    }

    public boolean injectInputEvent(InputEvent event, int mode) {
        throw new UnsupportedOperationException("Stub!");
    }
}

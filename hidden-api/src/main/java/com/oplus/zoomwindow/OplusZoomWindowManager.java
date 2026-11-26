package com.oplus.zoomwindow;

import android.content.Intent;
import android.os.Bundle;

public class OplusZoomWindowManager {
    public static final int WINDOWING_MODE_ZOOM = 100;
    public static final String EXTRA_WINDOW_MODE = "extra_window_mode";
    public static final int WINDOW_TYPE_UNDEFINE = 0;
    public static final int WINDOW_TYPE_ZOOM = 1;
    public static final int WINDOW_TYPE_MINIZOOM = 2;
    public static final int FLAG_DELETE_ZOOM_WINDOW = 1;
    public static final int FLAG_HIDE_ZOOM_WINDOW = 2;
    public static final int FLAG_ON_START_BY_MINI_ZOOM_BUTTON_FROM_ZOOM = 2;

    private OplusZoomWindowManager() {
        throw new UnsupportedOperationException("Stub!");
    }

    public static OplusZoomWindowManager getInstance() {
        throw new UnsupportedOperationException("Stub!");
    }

    public int startZoomWindow(Intent intent, Bundle bOptions, int userId, String callPkg) {
        throw new UnsupportedOperationException("Stub!");
    }

    public void startMiniZoomFromZoom(int startWay) {
        throw new UnsupportedOperationException("Stub!");
    }

    public OplusZoomWindowInfo getCurrentZoomWindowState() {
        throw new UnsupportedOperationException("Stub!");
    }

    public void hideZoomWindow(int flag) {
        throw new UnsupportedOperationException("Stub!");
    }

    public boolean isSupportZoomMode(String target, int userId, String callPkg, Bundle extension) {
        throw new UnsupportedOperationException("Stub!");
    }
}

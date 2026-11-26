package com.oplus.zoomwindow;

import android.graphics.Rect;
import android.os.Bundle;

public class OplusZoomWindowInfo {
    public boolean windowShown;
    public int windowType;
    public String zoomPkg;
    public int zoomUserId;
    public String cpnName;
    public Rect zoomRect;
    public float scale;
    public int rotation;
    public Bundle extension;

    public OplusZoomWindowInfo() {
        throw new UnsupportedOperationException("Stub!");
    }
}

package com.oplus.flexiblewindow;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

public class FlexibleWindowManager {
    public static final int FLEXIBLE_TASK_FULL_EVENT = 2001;
    public static final int FLEXIBLE_TASK_MINI_EVENT = 2002;
    public static final int FLEXIBLE_TASK_CLOSE_EVENT = 2003;
    public static final int FLEXIBLE_TASK_MENU_TO_SPLIT_SCREEN_EVENT = 2100;

    private FlexibleWindowManager() {
        throw new UnsupportedOperationException("Stub!");
    }

    public static FlexibleWindowManager getInstance() {
        throw new UnsupportedOperationException("Stub!");
    }

    public boolean isSupportPocketStudio(Context context) {
        throw new UnsupportedOperationException("Stub!");
    }

    public boolean isInPocketStudio(int displayId) {
        throw new UnsupportedOperationException("Stub!");
    }

    public boolean isMinimizedPocketStudio(int displayId) {
        throw new UnsupportedOperationException("Stub!");
    }

    public void setMinimizedPocketStudio(boolean minimized, int displayId) {
        throw new UnsupportedOperationException("Stub!");
    }

    public boolean toggleFlexibleWindow(Activity activity, int taskId, boolean isNeedAnimation, boolean isEnterZoom) {
        throw new UnsupportedOperationException("Stub!");
    }

    public boolean toggleFlexibleWindow(String toType) {
        throw new UnsupportedOperationException("Stub!");
    }

    public static void startTaskToSplit(Intent intent, int taskId, Bundle bundle) {
        throw new UnsupportedOperationException("Stub!");
    }

    public void exitSplitTask(int taskId, Bundle bundle) {
        throw new UnsupportedOperationException("Stub!");
    }

    public void closeSplitTask(int taskId, Bundle bundle) {
        throw new UnsupportedOperationException("Stub!");
    }

    public void notifyFlexibleTaskEvent(int taskId, int event, Bundle extra) {
        throw new UnsupportedOperationException("Stub!");
    }

    public boolean requestSplitWindowOperation(int taskId, int action, Bundle extra) {
        throw new UnsupportedOperationException("Stub!");
    }
}

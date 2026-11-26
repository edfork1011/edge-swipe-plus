package com.android.internal.statusbar;

import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

public interface IStatusBarService extends IInterface {
    void expandNotificationsPanel() throws RemoteException;
    void expandSettingsPanel(String subPanel) throws RemoteException;
    void collapsePanels() throws RemoteException;
    void toggleRecentApps() throws RemoteException;
    void startAssist(Bundle args) throws RemoteException;

    abstract class Stub {
        public static IStatusBarService asInterface(IBinder obj) {
            throw new UnsupportedOperationException("Stub!");
        }
    }
}

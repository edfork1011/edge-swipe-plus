package android.view;

import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

public interface IWindowManager extends IInterface {
    void showGlobalActions() throws RemoteException;
    void lockNow(Bundle options) throws RemoteException;
    void freezeRotation(int rotation) throws RemoteException;
    void thawRotation() throws RemoteException;

    abstract class Stub {
        public static IWindowManager asInterface(IBinder obj) {
            throw new UnsupportedOperationException("Stub!");
        }
    }
}

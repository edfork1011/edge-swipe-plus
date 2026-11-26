package android.app;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

public interface ITaskStackListener extends IInterface {
    void onTaskStackChanged() throws RemoteException;
    void onTaskFocusChanged(int taskId, boolean focused) throws RemoteException;

    abstract class Stub extends android.os.Binder implements ITaskStackListener {
        public Stub() {
            throw new UnsupportedOperationException("Stub!");
        }

        public static ITaskStackListener asInterface(IBinder obj) {
            throw new UnsupportedOperationException("Stub!");
        }

        @Override
        public IBinder asBinder() {
            throw new UnsupportedOperationException("Stub!");
        }
    }
}

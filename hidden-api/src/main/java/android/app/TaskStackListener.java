package android.app;

import android.os.RemoteException;

public abstract class TaskStackListener extends ITaskStackListener.Stub {
    public TaskStackListener() {
        throw new UnsupportedOperationException("Stub!");
    }

    @Override
    public void onTaskStackChanged() throws RemoteException {
        throw new UnsupportedOperationException("Stub!");
    }

    @Override
    public void onTaskFocusChanged(int taskId, boolean focused) throws RemoteException {
        throw new UnsupportedOperationException("Stub!");
    }
}

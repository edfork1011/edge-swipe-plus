package android.app;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;
import java.util.List;

public interface IActivityTaskManager extends IInterface {
    void registerTaskStackListener(ITaskStackListener listener) throws RemoteException;
    void unregisterTaskStackListener(ITaskStackListener listener) throws RemoteException;
    List<ActivityManager.RunningTaskInfo> getTasks(int maxNum) throws RemoteException;
    List<ActivityManager.RunningTaskInfo> getTasks(
        int maxNum,
        boolean filterOnlyVisibleRecents,
        boolean keepIntentExtra,
        int displayId
    ) throws RemoteException;
    boolean removeTask(int taskId) throws RemoteException;

    abstract class Stub {
        public static IActivityTaskManager asInterface(IBinder obj) {
            throw new UnsupportedOperationException("Stub!");
        }
    }
}

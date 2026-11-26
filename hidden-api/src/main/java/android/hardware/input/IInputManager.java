package android.hardware.input;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;
import android.view.InputEvent;

public interface IInputManager extends IInterface {
    boolean injectInputEvent(InputEvent ev, int mode) throws RemoteException;

    abstract class Stub {
        public static IInputManager asInterface(IBinder obj) {
            throw new UnsupportedOperationException("Stub!");
        }
    }
}

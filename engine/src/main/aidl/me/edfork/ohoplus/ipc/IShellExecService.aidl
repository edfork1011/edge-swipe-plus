package me.edfork.ohoplus.ipc;

import android.os.Bundle;

interface IShellExecService {
    Bundle execute(String command, boolean useRoot, int timeoutMs);
}

package dev.timurt.simplerecord.shell;

import dev.timurt.simplerecord.shell.IShellCallback;

interface IShellService {
    void setCallback(IShellCallback callback) = 1;

    /** Starts scrcpy-server and returns the read end of the audio pipe. */
    ParcelFileDescriptor startCapture(String serverPath, String scid, int bitRate) = 2;

    void stopCapture() = 3;

    /** kind: ShellContract.GRANT_*. Only the calling app package is accepted as a target. */
    boolean runGrant(int kind, String name, int userId) = 4;

    /** APK the shell process was started from; differs from the app's after an update. */
    String apkPath() = 5;

    /** Turns wireless debugging back on after Android drops it on a Wi-Fi change. */
    void setWirelessGuard(boolean enabled, boolean knownNetworksOnly, in String[] knownNetworks) = 6;

    /** Health snapshot; keys are ShellContract.STATUS_*. */
    Bundle status() = 7;

    /**
     * Starts the own capture (plan: ShellContract.DIRECT_PLAN_*) and returns the read end of its PCM pipe.
     * Stops scrcpy-server first; stopCapture stops either.
     */
    ParcelFileDescriptor startDirectCapture(String scid, int plan) = 8;

    void destroy() = 16777114;
}

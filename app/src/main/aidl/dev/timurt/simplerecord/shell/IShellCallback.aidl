package dev.timurt.simplerecord.shell;

oneway interface IShellCallback {
    void onCaptureEnded(String scid, int reason, String detail) = 1;

    /** The user turned wireless debugging on while connected to this network. */
    void onNetworkLearned(String ssid) = 2;
}

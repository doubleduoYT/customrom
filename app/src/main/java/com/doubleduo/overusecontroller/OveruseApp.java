package com.doubleduo.overusecontroller;

import android.app.Application;

/**
 * The app is declared persistent, so the system keeps this process alive and
 * restarts it if it dies. Starting the service here means it comes back even
 * when nothing sends BOOT_COMPLETED (e.g. after a crash or a force-stop).
 */
public class OveruseApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        OveruseService.start(this);
    }
}

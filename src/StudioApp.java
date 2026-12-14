package com.yihuashi.pic;

import android.app.Application;

public final class StudioApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        StudioDiagnostics.start(this);
    }
}

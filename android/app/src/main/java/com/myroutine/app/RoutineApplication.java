package com.myroutine.app;
import android.app.Application;
public class RoutineApplication extends Application {
    @Override public void onCreate(){super.onCreate();SettingsSync.init(this);SleepSync.refresh(this);}
}
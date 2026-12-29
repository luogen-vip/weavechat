package com.luogen.weavechat;

import android.app.Application;
import android.content.Intent;
import android.os.Build;

import com.luogen.weavechat.core.AccountStore;
import com.luogen.weavechat.service.LinkService;
import com.luogen.weavechat.ui4.Theme;

import org.jivesoftware.smack.android.AndroidSmackInitializer;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Theme.load(this);
        try {
            new AndroidSmackInitializer().initialize();
        } catch (Throwable ignored) {
        }
        try {
            Intent i = new Intent(this, LinkService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } catch (Exception ignored) {
        }
    }
}

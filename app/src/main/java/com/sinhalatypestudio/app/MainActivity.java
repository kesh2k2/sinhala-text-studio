package com.sinhalatypestudio.app;

import android.os.Bundle;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.view.WindowManager;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        SharedPreferences prefs = getSharedPreferences("studio_appearance", MODE_PRIVATE);
        String mode = prefs.getString("mode", "system");
        boolean systemDark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        boolean dark = "system".equals(mode) ? systemDark : "dark".equals(mode);
        setTheme(dark ? R.style.AppTheme_NoActionBarLaunch_Dark : R.style.AppTheme_NoActionBarLaunch_Light);
        androidx.core.splashscreen.SplashScreen splash = androidx.core.splashscreen.SplashScreen.installSplashScreen(this);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            splash.setOnExitAnimationListener(provider -> provider.remove());
        }
        registerPlugin(StudioMedia.class);
        registerPlugin(StudioAppearance.class);
        super.onCreate(savedInstanceState);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        String color = "system".equals(mode) && prefs.getBoolean("dark", systemDark) != systemDark
            ? (dark ? "#182231" : "#ffffff")
            : prefs.getString("color", dark ? "#182231" : "#ffffff");
        StudioAppearance.applyBars(this, color, dark);
        String launchColor = "system".equals(mode) && prefs.getBoolean("dark", systemDark) != systemDark
            ? (dark ? "#0b1018" : "#f8fafc")
            : prefs.getString("launchColor", dark ? "#0b1018" : "#f8fafc");
        int launchBackground = android.graphics.Color.parseColor(launchColor);
        getWindow().getDecorView().setBackgroundColor(launchBackground);
        if (getBridge() != null && getBridge().getWebView() != null) {
            getBridge().getWebView().setBackgroundColor(launchBackground);
        }
    }
}

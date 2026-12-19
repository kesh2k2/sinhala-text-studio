package com.sinhalatypestudio.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.view.Window;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.graphics.ColorUtils;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "StudioAppearance")
public class StudioAppearance extends Plugin {
    static void applyBars(Activity activity, String value, boolean dark) {
        int color;
        try { color = Color.parseColor(value); }
        catch (IllegalArgumentException error) { color = dark ? 0xff182231 : 0xffFFFFFF; }
        Window window = activity.getWindow();
        window.setStatusBarColor(color);
        window.setNavigationBarColor(color);
        window.getDecorView().setBackgroundColor(color);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        boolean lightSurface = ColorUtils.calculateLuminance(color) > 0.179;
        controller.setAppearanceLightStatusBars(lightSurface);
        controller.setAppearanceLightNavigationBars(lightSurface);
    }

    @PluginMethod
    public void apply(PluginCall call) {
        String color = call.getString("color", "#ffffff");
        String launchColor = call.getString("launchColor", color);
        String mode = call.getString("mode", "system");
        boolean dark = Boolean.TRUE.equals(call.getBoolean("dark", false));
        if (!color.matches("#[0-9a-fA-F]{6}")) { call.reject("Invalid theme colour"); return; }
        if (!launchColor.matches("#[0-9a-fA-F]{6}")) launchColor = color;
        if (!("light".equals(mode) || "dark".equals(mode) || "system".equals(mode))) mode = "system";
        getContext().getSharedPreferences("studio_appearance", Context.MODE_PRIVATE).edit()
            .putString("color", color).putString("launchColor", launchColor).putString("mode", mode).putBoolean("dark", dark).apply();
        getActivity().runOnUiThread(() -> { applyBars(getActivity(), color, dark); call.resolve(); });
    }
}

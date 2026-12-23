package com.xlm.circlesearch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/**
 * 开机恢复右下角长条：重启前用户开着长条（bar_on=true）且悬浮窗
 * 权限还在，就自动拉起 BarService；权限没了或启动被拦就安静放弃，
 * 不崩，用户打开圈搜手动开即可。
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null
                || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        boolean barOn = context.getSharedPreferences("circle_search",
                Context.MODE_PRIVATE).getBoolean("bar_on", false);
        if (!barOn || !Settings.canDrawOverlays(context)) return;
        try {
            context.startForegroundService(
                    new Intent(context, BarService.class));
        } catch (Exception ignored) {
            // 系统拦下前台服务启动时不崩，打开圈搜手动开启即可
        }
    }
}

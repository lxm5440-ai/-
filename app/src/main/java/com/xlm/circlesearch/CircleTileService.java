package com.xlm.circlesearch;

import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/**
 * 快捷设置磁贴（Quick Settings Tile）：
 * 下拉控制中心点击「圈搜」即可收起面板并截屏进入圈选。
 */
public class CircleTileService extends TileService {
    @Override
    public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean ready = Settings.canDrawOverlays(this);
        tile.setState(ready ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel("圈搜");
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(ready ? "点击圈选" : "需悬浮窗");
        }
        tile.updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先在圈搜主页开启悬浮窗权限", Toast.LENGTH_SHORT).show();
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    startActivityAndCollapse(android.app.PendingIntent.getActivity(
                            this, 0, i, android.app.PendingIntent.FLAG_IMMUTABLE));
                } else {
                    startActivityAndCollapse(i);
                }
            } catch (Exception ignored) {
            }
            return;
        }
        BarService.hideTemporarily(3500);
        Intent circle = new Intent(this, CircleService.class);
        circle.putExtra("delay_ms", 650L);
        try {
            startService(circle);
        } catch (Exception e) {
            Toast.makeText(this, "启动圈选失败，请打开圈搜重试", Toast.LENGTH_SHORT).show();
        }
        // 收起下拉通知栏，确保截到的是下方应用界面
        if (Build.VERSION.SDK_INT >= 34) {
            Intent home = new Intent(this, AssistActivity.class);
            home.putExtra("from_tile", true);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivityAndCollapse(android.app.PendingIntent.getActivity(
                        this, 1, home, android.app.PendingIntent.FLAG_IMMUTABLE
                                | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
            } catch (Exception ignored) {
            }
        } else {
            try {
                sendBroadcast(new Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS));
            } catch (Exception ignored) {}
        }
    }
}

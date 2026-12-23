package com.xlm.circlesearch;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

/**
 * 系统默认数字助手入口（ACTION_ASSIST）：
 * 可在系统设置里将「圈搜」设为默认助手应用，长按 Home/底角上滑直接唤起圈选。
 */
public class AssistActivity extends Activity {
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        boolean fromTile = getIntent() != null
                && getIntent().getBooleanExtra("from_tile", false);
        if (!fromTile) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先在圈搜主页开启悬浮窗权限", Toast.LENGTH_SHORT).show();
                try {
                    startActivity(new Intent(this, MainActivity.class));
                } catch (Exception ignored) {
                }
            } else {
                BarService.hideTemporarily(3500);
                Intent circle = new Intent(this, CircleService.class);
                circle.putExtra("delay_ms", 260L);
                try {
                    startService(circle);
                } catch (Exception e) {
                    Toast.makeText(this, "唤起圈选失败", Toast.LENGTH_SHORT).show();
                }
            }
        }
        overridePendingTransition(0, 0);
        finish();
    }
}

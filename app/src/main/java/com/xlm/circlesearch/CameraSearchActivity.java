package com.xlm.circlesearch;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;

/**
 * 轻量拍照识图入口：调用系统相机拍照后直接送入 CircleService 圈选/搜图/翻译，
 * 无需引入 CameraX 大依赖。
 */
public class CameraSearchActivity extends Activity {
    private static final int REQ_CAMERA = 301;
    private File photoFile;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // 拍照期间进程被杀/横竖屏重建时恢复照片路径，不然拍完找不回图
        if (saved != null) {
            String path = saved.getString("photo_path");
            if (path != null) photoFile = new File(path);
            if (photoFile != null) return; // 已在等相机结果，不重复拉相机
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先开启悬浮窗权限", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        try {
            File dir = new File(getCacheDir(), "camera");
            if (!dir.exists() && !dir.mkdirs()) {
                Toast.makeText(this, "创建缓存目录失败", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            photoFile = new File(dir, "cap_" + System.currentTimeMillis() + ".jpg");
            Uri uri = FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", photoFile);
            Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            cam.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(cam, REQ_CAMERA);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开相机：" + e.getClass().getSimpleName(),
                    Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (photoFile != null) {
            out.putString("photo_path", photoFile.getAbsolutePath());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CAMERA && resultCode == RESULT_OK
                && photoFile != null && photoFile.exists() && photoFile.length() > 0) {
            Intent circle = new Intent(this, CircleService.class);
            circle.putExtra("image_path", photoFile.getAbsolutePath());
            try {
                startService(circle);
            } catch (Exception e) {
                Toast.makeText(this, "唤起圈选失败，请打开圈搜重试",
                        Toast.LENGTH_SHORT).show();
            }
        } else if (photoFile != null && photoFile.exists()) {
            // 取消拍照时清理空文件
            photoFile.delete();
        }
        finish();
    }
}

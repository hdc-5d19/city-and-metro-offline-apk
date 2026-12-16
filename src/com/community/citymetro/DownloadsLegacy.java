package com.community.citymetro;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.MediaScannerConnection;
import android.os.Environment;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Android 9 及以下：有存储权限时写公共“下载/城市与地铁”，否则退到应用专属外部目录。
 * 这样即使不弹权限申请，导出也不会失败；并在 Toast 中给出真实路径。
 */
final class DownloadsLegacy {
    private DownloadsLegacy() { }

    static String save(Context ctx, String fileName, String mime, File body) throws IOException {
        boolean granted = ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;

        File dir;
        String label;
        if (granted) {
            dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "城市与地铁");
            label = "下载/城市与地铁/";
        } else {
            File ext = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (ext == null) ext = ctx.getFilesDir();
            dir = new File(ext, "城市与地铁");
            label = "应用专属下载目录/";
        }
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建下载目录");

        File dest = uniqueFile(dir, fileName);
        try (InputStream in = new BufferedInputStream(new FileInputStream(body));
             OutputStream out = new BufferedOutputStream(new FileOutputStream(dest))) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        if (granted) {
            try {
                MediaScannerConnection.scanFile(ctx,
                        new String[]{dest.getAbsolutePath()}, new String[]{mime}, null);
            } catch (Exception ignored) { }
        }
        return label + dest.getName();
    }

    private static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = name;
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            base = name.substring(0, dot);
            ext = name.substring(dot);
        }
        for (int i = 1; i < 10000; i++) {
            File candidate = new File(dir, base + " (" + i + ")" + ext);
            if (!candidate.exists()) return candidate;
        }
        return new File(dir, base + "_" + System.currentTimeMillis() + ext);
    }
}

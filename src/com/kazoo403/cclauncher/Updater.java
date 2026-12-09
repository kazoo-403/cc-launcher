package com.kazoo403.cclauncher;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;

// 家のLANに置いた新しい版を取ってきて入れ替える。
// - 押すたびに裏で update_url の version.json を見て、新しければ APK を落としておく
// - 次に押した時、落としてある APK が新しければ、Claude を開く代わりに入れ替えを始める
// update_url が空（公開版の既定）なら何もしない。APK の署名は Android が確かめるので、
// 同じ鍵で署名した APK でなければ入らない。
final class Updater {
    private static final String TAG = "CCLauncher";
    private static final String APK_NAME = "claude-code-launcher.apk";
    private static final int CONNECT_TIMEOUT_MS = 1500;
    private static final int READ_TIMEOUT_MS = 5000;

    static final String ACTION_INSTALL_RESULT = "com.kazoo403.cclauncher.INSTALL_RESULT";
    private static final String KEY_ATTEMPTED = "attempted_version";
    private static final String KEY_ATTEMPTED_AT = "attempted_at";
    private static final long RETRY_AFTER_MS = 24L * 60 * 60 * 1000;
    private static final AtomicBoolean checking = new AtomicBoolean(false);

    private Updater() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("updater", Context.MODE_PRIVATE);
    }

    static File pendingFile(Context ctx) {
        return new File(ctx.getFilesDir(), "update.apk");
    }

    @SuppressWarnings("deprecation") // versionCode は 8 用
    private static long versionOf(PackageInfo info) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? info.getLongVersionCode() : info.versionCode;
    }

    private static long currentVersion(Context ctx) {
        try {
            return versionOf(ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0));
        } catch (PackageManager.NameNotFoundException e) {
            return Long.MAX_VALUE;
        }
    }

    // 落としてある新しい版があれば入れ替えを始めて true を返す
    static boolean installIfReady(Activity activity) {
        File apk = pendingFile(activity);
        if (!apk.exists()) return false;
        PackageInfo info = activity.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        long current = currentVersion(activity);
        if (info == null || !activity.getPackageName().equals(info.packageName) || versionOf(info) <= current) {
            // 入れ替え済み・壊れている・別アプリのものは捨てる
            apk.delete();
            return false;
        }
        long target = versionOf(info);
        SharedPreferences sp = prefs(activity);
        if (sp.getLong(KEY_ATTEMPTED, 0) == target) {
            // 前に試して入らなかった版（取り消し・確認画面が出なかった等）。今回は諦めて Claude を開き、
            // 1日たつまで取り直さない。押すたびに更新を試して Claude が開かなくなるのを防ぐ
            Log.i(TAG, "skip update " + target + ": already attempted");
            apk.delete();
            return false;
        }
        sp.edit().putLong(KEY_ATTEMPTED, target).putLong(KEY_ATTEMPTED_AT, System.currentTimeMillis()).commit();
        Log.i(TAG, "install update " + current + " -> " + target);
        try {
            startInstall(activity, apk);
            Toast.makeText(activity, "ランチャーを更新します", Toast.LENGTH_SHORT).show();
            return true;
        } catch (Exception e) {
            Log.w(TAG, "install failed: " + e);
            apk.delete();
            return false;
        }
    }

    private static void startInstall(Activity activity, File apk) throws Exception {
        PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(activity.getPackageName());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // 自分自身の更新なら確認なしで入れられる場合がある（端末と入れ方次第。だめなら確認画面が出る）
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                copy(in, out);
                session.fsync(out);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE;
            // 結果は放送（ブロードキャスト）で、開いたまま待っている MainActivity が受け取る。
            // 確認画面は MainActivity が自分で出す（画面を出している間なら Android に止められない）
            Intent resultIntent = new Intent(ACTION_INSTALL_RESULT).setPackage(activity.getPackageName());
            PendingIntent result = PendingIntent.getBroadcast(activity, 0, resultIntent, flags);
            session.commit(result.getIntentSender());
        }
    }

    // 裏で新しい版を探して、あれば落としておく（次に押した時に入れ替える）
    static void checkInBackground(Context ctx) {
        // build.ps1 は R.java を作らないので、名前でリソースを引く
        int id = ctx.getResources().getIdentifier("update_url", "string", ctx.getPackageName());
        String base = id == 0 ? "" : ctx.getString(id).trim();
        if (base.isEmpty()) return;
        Context app = ctx.getApplicationContext();
        // 続けて押された時に2本が同じ update.apk.part へ書かないよう、同時に走るのは1本だけ
        if (!checking.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                JSONObject v = new JSONObject(new String(fetch(base + "version.json"), "UTF-8"));
                long latest = v.getLong("versionCode");
                long current = currentVersion(app);
                Log.i(TAG, "update check: current=" + current + " latest=" + latest);
                if (latest <= current) return;
                SharedPreferences sp = prefs(app);
                if (sp.getLong(KEY_ATTEMPTED, 0) == latest
                        && System.currentTimeMillis() - sp.getLong(KEY_ATTEMPTED_AT, 0) < RETRY_AFTER_MS) {
                    Log.i(TAG, "update " + latest + " attempted recently; wait");
                    return;
                }
                if (sp.getLong(KEY_ATTEMPTED, 0) == latest) sp.edit().remove(KEY_ATTEMPTED).apply();
                File tmp = new File(app.getFilesDir(), "update.apk.part");
                try (OutputStream out = new FileOutputStream(tmp)) {
                    out.write(fetch(base + APK_NAME));
                }
                if (!tmp.renameTo(pendingFile(app))) tmp.delete();
                Log.i(TAG, "update downloaded: " + latest);
            } catch (Exception e) {
                // 家の外・BTOが止まっている時はここに来る。黙って次回に回す
                Log.i(TAG, "update check skipped: " + e);
            } finally {
                checking.set(false);
            }
        }, "update-check").start();
    }

    private static byte[] fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(READ_TIMEOUT_MS);
        c.setUseCaches(false);
        try {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode() + " " + url);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                copy(in, buf);
                return buf.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
    }
}

package com.kazoo403.cclauncher;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.widget.Toast;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import java.lang.reflect.Method;

// Claude アプリを前面に出す。
// - 裏で生きていれば、さっきまでの画面（チャットでも Code のセッションでも）にそのまま戻る
// - 生きていなかった（起動し直しになった）時だけ、続けて claude.ai/code を開いて Code の画面にする
// 生きていたかどうかは他アプリから直接は見えないので、「使用状況へのアクセス」の記録で、
// 前面に出た Claude の画面が前回と同じインスタンスか（＝起動し直していないか）を見て判断する。
// 使用状況へのアクセスが無い時は、前面に出すだけ（v1.1 と同じ）。
// あわせて、家のLANに新しい版があれば取ってくる（Updater）。
public class MainActivity extends Activity {
    private static final String TAG = "CCLauncher";
    private static final String URL = "https://claude.ai/code";
    private static final String CLAUDE_PACKAGE = "com.anthropic.claude";
    private static final long POLL_INTERVAL_MS = 150;
    private static final long POLL_TIMEOUT_MS = 6000;
    private static final long LOOKBACK_MS = 30L * 24 * 60 * 60 * 1000;

    private static final long INSTALL_WAIT_MS = 8000;
    private boolean waitingInstall;
    private BroadcastReceiver installReceiver;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private UsageStatsManager usm;
    private long launchedAt;
    private int previousInstance;
    private long previousSeenAt; // 起動前に見えていた Claude の最後の記録の時刻（記録の時計で）

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 新しい版を落としてあれば、今回は Claude を開かずに入れ替える。
        // 結果（確認画面が要るか）はこの（透明な）画面を開いたまま受け取り、確認画面もここから出す。
        // 待っても結果が来なければ、諦めて Claude を開く
        if (Updater.pendingFile(this).exists()) {
            registerInstallReceiver();
            if (Updater.installIfReady(this)) {
                // 待ち時間は onResume から数える（下）
                waitingInstall = true;
                return;
            }
        }
        openClaude();
    }

    @SuppressWarnings("deprecation") // registerReceiver の2引数版・getParcelableExtra(String) は古い Android 用
    private void registerInstallReceiver() {
        installReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent in) {
                int status = in.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                String message = in.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Log.i(TAG, "install status=" + status + " " + message);
                if (!waitingInstall) return;
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = in.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        waitingInstall = false;
                        startActivity(confirm);
                        finish();
                    }
                    // 確認画面の Intent が無ければ、待ち時間切れで Claude を開く
                } else if (status != PackageInstaller.STATUS_SUCCESS) {
                    // 取り消し・失敗。APK は捨てる（同じ版は1日たつまで取り直さない＝Updater）。今回は Claude を開く
                    waitingInstall = false;
                    Updater.pendingFile(c).delete();
                    Toast.makeText(c, "更新できなかった: " + message, Toast.LENGTH_LONG).show();
                    openClaude();
                }
            }
        };
        IntentFilter filter = new IntentFilter(Updater.ACTION_INSTALL_RESULT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(installReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(installReceiver, filter);
        }
    }

    // 入れ替えの結果待ちの時間切れ。Play プロテクトの確認など別の画面が前に出ている間は数えない
    // （数えると、その画面の上に Claude をかぶせて消してしまう）。この画面が前に戻った時から数える
    private final Runnable installTimeout = () -> {
        if (!waitingInstall) return;
        waitingInstall = false;
        Log.i(TAG, "install result timeout: open Claude");
        openClaude();
    };

    @Override
    protected void onResume() {
        super.onResume();
        if (waitingInstall) handler.postDelayed(installTimeout, INSTALL_WAIT_MS);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(installTimeout);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (installReceiver != null) unregisterReceiver(installReceiver);
        super.onDestroy();
    }

    private void openClaude() {
        Updater.checkInBackground(this);

        Intent launch = getPackageManager().getLaunchIntentForPackage(CLAUDE_PACKAGE);
        if (launch == null) {
            openUrl();
            finish();
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        if (!hasUsageAccess()) {
            Log.i(TAG, "no usage access: bring to front only");
            startActivity(launch);
            finish();
            return;
        }

        usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        launchedAt = System.currentTimeMillis();
        previousInstance = lastClaudeInstance(launchedAt - LOOKBACK_MS, launchedAt);
        Log.i(TAG, "previous instance=" + previousInstance);
        startActivity(launch);
        handler.postDelayed(this::poll, POLL_INTERVAL_MS);
    }

    private void poll() {
        long now = System.currentTimeMillis();
        // 端末によっては記録の時刻が実時間より遅れる（Fire HD 8 で約1秒）。launchedAt と比べず、
        // 起動前に見えていた最後の記録より新しいかで見分ける（同じ時計どうしで比べる）
        long from = previousSeenAt > 0 ? previousSeenAt : launchedAt - 5000;
        UsageEvents events = usm.queryEvents(from, now + 1000);
        UsageEvents.Event e = new UsageEvents.Event();
        while (events.hasNextEvent()) {
            events.getNextEvent(e);
            if (!CLAUDE_PACKAGE.equals(e.getPackageName())) continue;
            if (e.getEventType() != UsageEvents.Event.ACTIVITY_RESUMED) continue;
            if (e.getTimeStamp() <= previousSeenAt || e.getTimeStamp() < from) continue;
            int instance = instanceOf(e);
            // 番号が読めない端末（-1）は判断できないので、前面に出すだけ（v1.1 と同じ）。
            // 前回の画面が分からない（初回・記録切れ＝0）なら起動し直し扱い
            boolean restarted = instance >= 0 && previousInstance >= 0
                    && (previousInstance == 0 || instance != previousInstance);
            Log.i(TAG, "resumed instance=" + instance + " after " + (e.getTimeStamp() - launchedAt)
                    + "ms restarted=" + restarted);
            if (restarted) openUrl();
            finish();
            return;
        }
        if (now - launchedAt > POLL_TIMEOUT_MS) {
            Log.i(TAG, "timeout: leave as is");
            finish();
            return;
        }
        handler.postDelayed(this::poll, POLL_INTERVAL_MS);
    }

    // 指定期間で最後に記録された Claude の画面のインスタンス番号（無ければ 0）
    private int lastClaudeInstance(long from, long to) {
        UsageEvents events = usm.queryEvents(from, to);
        UsageEvents.Event e = new UsageEvents.Event();
        int last = 0;
        while (events.hasNextEvent()) {
            events.getNextEvent(e);
            if (!CLAUDE_PACKAGE.equals(e.getPackageName())) continue;
            int t = e.getEventType();
            if (t == UsageEvents.Event.ACTIVITY_RESUMED || t == UsageEvents.Event.ACTIVITY_PAUSED
                    || t == UsageEvents.Event.ACTIVITY_STOPPED) {
                last = instanceOf(e);
                previousSeenAt = e.getTimeStamp();
            }
        }
        return last;
    }

    // UsageEvents.Event#getInstanceId は公開APIではないのでリフレクションで読む
    private static int instanceOf(UsageEvents.Event e) {
        try {
            Method m = UsageEvents.Event.class.getMethod("getInstanceId");
            return (Integer) m.invoke(e);
        } catch (Exception ex) {
            Log.w(TAG, "getInstanceId unavailable: " + ex);
            return -1;
        }
    }

    @SuppressWarnings("deprecation") // checkOpNoThrow は 8・9 用
    private boolean hasUsageAccess() {
        AppOpsManager ops = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
        // unsafeCheckOpNoThrow は API 29 から。minSdk 26 なので 8・9 では古い方を使う
        int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), getPackageName())
                : ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private void openUrl() {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(URL));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.setPackage(CLAUDE_PACKAGE);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException ex) {
            // Claude アプリが無ければブラウザで開く
            intent.setPackage(null);
            startActivity(intent);
        }
    }
}

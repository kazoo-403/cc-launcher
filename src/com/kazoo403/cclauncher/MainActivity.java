package com.kazoo403.cclauncher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

// 起動したら Claude アプリを前面に出して即終了する（裏で生きていれば、さっきまでの画面に戻る）。
// Claude アプリの起動用インテントが取れない時だけ、claude.ai/code（Claude Code の新規セッション）を開く
public class MainActivity extends Activity {
    private static final String URL = "https://claude.ai/code";
    private static final String CLAUDE_PACKAGE = "com.anthropic.claude";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent launch = getPackageManager().getLaunchIntentForPackage(CLAUDE_PACKAGE);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
        } else {
            openUrl();
        }
        finish();
    }

    private void openUrl() {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(URL));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.setPackage(CLAUDE_PACKAGE);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            // Claude アプリが無ければブラウザで開く
            intent.setPackage(null);
            startActivity(intent);
        }
    }
}

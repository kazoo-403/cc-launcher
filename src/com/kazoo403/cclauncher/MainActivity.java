package com.kazoo403.cclauncher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

// 起動したら Claude アプリで claude.ai/code（Claude Code の新規セッション）を開いて即終了する
public class MainActivity extends Activity {
    private static final String URL = "https://claude.ai/code";
    private static final String CLAUDE_PACKAGE = "com.anthropic.claude";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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
        finish();
    }
}

# CC Launcher

Android の Claude アプリ（`com.anthropic.claude`）を1タップで前面に出すランチャー。

Claude アプリが裏で生きていれば、さっきまで見ていた画面（Claude Code のセッションなど）にそのまま戻る。毎回新規セッションを開くと、見たいだけの時でも入力欄にフォーカスが当たってキーボードが出てしまうため、この形にしている。

Claude アプリが起動し直しになった時（「使用状況へのアクセス」を許可していて、前面に出た画面が前回と別のインスタンスだった時）と、起動用インテントが取れない時は、`https://claude.ai/code`（Claude Code の新規セッション画面）を Claude アプリ指定で開く。使用状況へのアクセスが無ければ前面に出すだけ。Claude アプリが入っていなければブラウザで開く。

> Anthropic とは無関係の非公式アプリです。Unofficial; not affiliated with Anthropic.

## ビルド

Gradle は使わず、Android SDK の build-tools と JDK だけでビルドする（Windows / PowerShell）。

- JDK 11 以上
- Android SDK（`%LOCALAPPDATA%\Android\Sdk`）の build-tools 36.0.0 と platforms/android-36

```powershell
.\build.ps1           # build\claude-code-launcher.apk ができる
.\build.ps1 -Install  # ビルドして adb で接続中の端末に入れる
```

署名は `~/.android/debug.keystore`（無ければ作る）。

## アプリ名・アイコンを手元だけ変える

`res-local/` を作ると、ビルド時に `res/` の上に重ねる。`.gitignore` 済みなので公開側には出ない。

```
res-local/
  values/strings.xml          <string name="app_name">…</string>
  values/colors.xml           <color name="ic_background">…</color>
  drawable/ic_foreground.xml  アイコンの前景（108dp のベクター）
```

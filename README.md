# CC Launcher

Android の Claude アプリで、Claude Code の新規セッション画面を1タップで開くランチャー。

Claude アプリは起動するとチャット画面が出るので、Claude Code を使うにはメニューから切り替えて新規セッションを作る手間がかかる。このアプリは `https://claude.ai/code` を Claude アプリ（`com.anthropic.claude`）指定で開いて即終了するだけ。Claude アプリが入っていなければブラウザで開く。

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

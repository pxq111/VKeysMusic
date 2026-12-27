# VKeys Music — 项目硬纪律（所有 AI / 协作者必读）

1. **未经用户明确要求，绝不自动上传 GitHub / 云端**
   - 禁止擅自 `git push`、`git push --force`、覆盖远端 tag、替换 GitHub Release APK、推送 `update-site`。
   - 只有用户当场明确说“上传 / 推到 GitHub / 发版到云端”时才允许执行上述操作。

2. **版本号规则**
   - 本地测试、未上传云端：保持 `versionCode` 与 `versionName` 不变。
   - 用户明确要求正式上传 GitHub 发版时：必须递增 `versionCode`（可运行 `python scripts/release.py [versionName]` 自动递增并打出正式签名包），不要覆盖同一个 `@vX.Y.Z` tag 下的旧 APK（jsDelivr 等镜像会缓存旧包导致更新混乱）。
   - 发版后同步更新 `AboutActivity` 的 `RELEASES` 更新日志、`PROGRESS.md`、`update-site/latest.json` 与 `update-site/app.apk`。

3. **签名与安装纪律**
   - 正式 Release 包使用 `keystore/vkeys-release.jks`（仅用于正式发版；证书 SHA-256 `7367015f…`）。密码在 `keystore.properties`，两者均已 gitignore，**绝不可提交或上传**。
   - **用户手机当前的实际印章**是项目内 `.android-home/debug.keystore`（alias `androiddebugkey`，storepass/keypass 均为 `android`，证书 SHA-256 `2ec7f8b8…222274`，2026-11-15 首次装机沿用至今）。注意：`C://Users//user//.android//debug.keystore`（`98c8ed…`）和 `vkeys-release.jks`（`7367015f…`）**都不是手机当前印章**，用它们打包装上去会弹「签名不一致需卸载」清空数据！
   - **凡交付给用户的 APK 一律确保签名为 `2ec7f8b8ae6ed449f34d511501cf2ad84df5ff2e83b334d1970c66c4d2222274` 这枚印章**：最稳做法是打 `:app:assembleRelease`（本地版本保持 3.4.4/83 不变）后用 `apksigner` 重签，不要直接交付默认 `assembleDebug` 包（容易签成 `98c8ed…`）：
     ```bat
     C:\Users\user\AppData\Local\Android\Sdk\build-tools\35.0.0\apksigner.bat sign --ks ".android-home\debug.keystore" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --v1-signing-enabled true --v2-signing-enabled true --out "交付包.apk" "app\build\outputs\apk\release\app-release.apk"
     C:\Users\user\AppData\Local\Android\Sdk\build-tools\35.0.0\apksigner.bat verify --print-certs "交付包.apk"
     ```
     verify 打印的 SHA-256 与上述 `2ec7f8b8…` 完全一致后才能发给用户。

4. **用户手机零打扰纪律**
   - 用户可能正在用手机打游戏。只允许执行 `adb install -r` 静默覆盖安装与只读 `adb shell dumpsys package` 查询。
   - 未经用户明确允许，**严禁** `monkey`、`am start` 拉起页面、`input tap/swipe` 模拟操作、主动截屏。

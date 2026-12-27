# VKeys Music Windows 桌面版（Electron）

与 VKeys Music 手机版同源设计、支持口令歌单双向互通的独立 Windows 客户端（`electron-builder` 打包）。

## 直接下载与安装

到本仓库 GitHub **Releases** 页找到标题带 **`Windows 桌面版`**（标签 `desktop-v*`）的发布，下载下面两个文件之一：

- `VKeysMusic-Setup-1.0.0.exe`：标准安装版，可选安装目录、创建桌面快捷方式。
- `VKeysMusic-Portable-1.0.0.exe`：免安装便携版，双击即用，不写注册表。

> **首次打开提示说明**：由于本地构建包未购买商业代码签名证书，Windows SmartScreen 或火绒可能弹出蓝色/安全提示，点击「仍要运行 / 允许程序运行」即可。如果电脑装有火绒，请允许本软件自身的网络与本地代理进程（本地流代理只监听 `127.0.0.1`）。

## 功能一览

- **四大主 Tab**：首页、本地音乐（可导入硬盘 MP3/FLAC/WAV 本地文件播放）、最近播放、我的（4 组 10 行精简归口）。
- **首页 6 子 Tab**：推荐场景、QQ 实时四大榜单、我的歌单与红心、66 位歌手头像墙（下接 30 个曲风）、30 个分类曲风、口味精选电台。
- **多源播放与自动缓存**：VKeys 直连与酷我车机原版通道并行竞速、网易云 Meting 回退；播放失败自动换源。本地 `127.0.0.1` 音频代理解决跨域与 Referer，边下边存到本地磁盘，听过一遍的歌重播秒开。
- **歌单**：新建、红心、QQ / 网易云 / B站公开收藏夹链接导入，以及 `VKS1:` 压缩口令分享/导入（**与 VKeys 手机版双向互通**）。歌单详情内置搜索与歌手筛选、BPM 实测体检与重排（未实测不编造 BPM）。
- **歌词与桌面歌词**：逐行同步滚动、点击歌词跳转、字号/偏移调节、外语歌词翻译（MyMemory / Google gtx）、歌词海报；Windows 透明置顶桌面歌词（播放时显示、暂停隐藏，可解锁拖动位置）。
- **音乐档案与听歌报告**：Background 文案默认收起 4 行可展开、专辑曲目连播、本地 WebAudio 解码计算 BPM / 调性 / 能量曲线（可点击跳转）/ 音高轨迹、韵脚与意象统计、相似音色推荐；听歌报告含六维雷达与可保存 PNG 的听歌人格海报。
- **播放增强**：5 段 WebAudio 均衡器（预设 + 自定义 ±12dB）、淡入淡出、倍速、睡眠定时（含播完本批歌、最后 5 分钟渐弱）。

## 本地开发与手动打包

要求 Node.js 18+（推荐 20/22）：

```bash
cd desktop
npm install
npm start        # 开发运行
npm run dist     # 在 dist/ 目录生成 NSIS 安装版与 Portable 便携版
```

## 发布到 GitHub（不干扰手机版）

已内置工作流 `.github/workflows/desktop-build.yml`：

1. 推送代码后，**切勿**改动安卓端的 `v*` 标签、`latest.json` 或 `update-site`。
2. 手动方式：在 GitHub `Actions → Build Windows Desktop EXE (isolated)` 点 **Run workflow**，构建完成后从运行详情页下载 `VKeysMusic-Windows-EXE` artifact 压缩包自行上传到 Release。
3. 自动方式：打独立标签并推送，例如：
   ```bash
   git tag desktop-v1.0.0
   git push origin desktop-v1.0.0
   ```
   云端会自动打包两个 EXE 并发布到**独立的 GitHub Release**（标签 `desktop-v1.0.0`，且 `make_latest: false` 不会抢占仓库 Latest 标记，手机 Updater 不受影响）。

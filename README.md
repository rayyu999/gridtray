# GridTray（格屉）

安卓 WebDAV 文件管理器。简洁、顺手、高性能。

## 当前状态：原型 v0.1（M0 + M1 核心，已对照设计稿）

- 服务器管理：添加 / 测试连接 / 编辑 / 删除，密码用 Android Keystore AES-GCM 加密保存
- 文件浏览：面包屑导航、列表 / 网格视图、排序、长按多选、下拉刷新、左缘右滑返回
- 操作：新建文件夹、重命名、移动 / 复制（目标目录 picker）、删除（含多选）、上传（SAF 多选）、下载到本机目录（SAF）
- 预览：深色预览页，图片、文本（前 256 KB）、音频、视频（支持 Range 拖动）
- 深色 / 浅色跟随系统；底部弹层、骨架屏、空/错状态、进度条与 toast

未做：本机存储浏览、缩略图缓存、虚拟列表、信任自签名证书开关、断点续传、前台服务、SMB。

## 构建

```bash
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools   # 或你的 SDK 路径
export JAVA_HOME=/opt/homebrew/opt/openjdk@17
android/build.sh
# 产物：dist/GridTray-Android.apk
```

## 目录
- `CONTEXT.md` — 方案、桥接协议、状态（接手先读这个）
- `android/` — APK 工程（Java + WebView 前端）
- `docs/design/` — UI 设计稿（MiniMax-M4 产出）
- `dev/` — 浏览器里跑前端用的 mock 与测试脚本

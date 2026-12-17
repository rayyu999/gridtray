# GridTray（格屉）

支持本机存储（默认）与 WebDAV 服务器。简洁、顺手、高性能。

## 当前状态：原型 v0.1（M0 + M1 核心，已对照设计稿）

- 首页与导航：启动进入首页（本机存储用量：已用 / 剩余 / 总量 + 收藏 / 标签入口 + WebDAV 服务器列表）；底部浮动标签栏（纯图标）切换 首页 / 本机 / 设置（默认视图、默认排序、检查更新：仅正式版或含预发布版）
- 收藏与标签：首页「收藏」「标签」入口可查看；预览页可点星标收藏、打多个标签；长按多选可批量收藏（标签需单选一个项目）；标签页可按标签筛选并移除标签；数据存在本机 WebView 本地存储（按服务器 + 路径记录）
- 本机存储：首次进入需授予“所有文件访问”权限；浏览、新建文件夹、重命名、移动 / 复制、删除、预览
- 服务器管理：添加 / 测试连接 / 编辑 / 删除 WebDAV 服务器，密码用 Android Keystore AES-GCM 加密保存
- 文件浏览：面包屑导航、列表 / 网格视图、排序、长按多选、下拉刷新、左缘右滑返回
- 操作：新建文件夹、重命名、移动 / 复制（目标目录 picker）、删除（含多选）；WebDAV 另支持上传（SAF 多选）、下载到本机目录（SAF）
- 预览：深色预览页，图片（含 TIFF，原生解码后显示）、文本（前 256 KB）、音频、视频（支持 Range 拖动）
- 深色 / 浅色跟随系统；底部弹层、骨架屏、空/错状态、进度条与 toast

未做：本机存储 ↔ WebDAV 互传（本机不显示上传/下载）、缩略图缓存、虚拟列表、信任自签名证书开关、断点续传、前台服务、SMB；TIFF 预览不支持 JPEG 压缩、BigTIFF、分离通道、YCbCr 与方向标记；收藏/标签按路径记录，重命名或移动后旧记录失效，且仅存本机、清应用数据会丢失。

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

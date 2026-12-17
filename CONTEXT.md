# GridTray（格屉）· 项目上下文

安卓文件管理器，管理 WebDAV 远程文件（后续加本机存储）。界面简洁、美观、易操作、高性能。

## 关键决策
- 名称：GridTray / 格屉。包名 `io.github.rayyu999.gridtray`。
- 技术栈沿用 `photo-desk/android` 的做法：**Java + WebView 前端 + `build.sh`（aapt2 / javac / d8，无 Gradle、无 Kotlin）**。最低 Android 8.0（API 26），target 35。
- 前端是纯本地 HTML/CSS/JS 单页，无 CDN、无外部字体/图标库（内联 SVG）。与原生通过 WebMessagePort 传 JSON（见 `android/web/bridge.js`）。
- 性能原则：网络/解析/解码全在原生线程；WebView 只收 JSON 列表；目录一次只 `PROPFIND Depth: 1`；大文件流式不落内存；列表只渲染可视区。
- UI/UX 设计委托给 `claudeAgent/minimax-cn/MiniMax-M4[1m]`（high），产出在 `docs/design/`。前端按设计稿实现。

## 目录
- `android/` 安卓壳 + WebDAV 客户端（`src/io/github/rayyu999/gridtray/`）
  - `MainActivity.java` WebView、WebMessagePort 桥、`/raw/` 预览流代理、SAF 文件选择
  - `WebDavStore.java` 零依赖 RFC 4918 客户端（源自 photo-desk，补了 PUT/COPY/流式 GET/进度）
  - `CredentialStore.java` 服务器配置 + Keystore AES-GCM 加密密码（源自 photo-desk）
  - `RemoteEntry.java` 目录项与路径工具（源自 photo-desk）
  - `web/` 前端（`bridge.js`、`index.html`、`app.js`、`style.css`）
- `docs/design/` UI 设计稿（`ui-spec.md`、`mockup.html`）

## 桥接协议（WebMessagePort，JSON）
请求：`{rid, action, ...}`；响应：`{rid, ok:true, data}` 或 `{rid, ok:false, error}`；原生主动事件：`{event, ...}`。

| action | 参数 | 返回 data |
|---|---|---|
| `serversList` | | `[{id,label,baseUrl,username,hasPassword}]` |
| `serverTest` | `{baseUrl, username, password?, id?}` | `{ok:true}`（失败走 error） |
| `serverSave` | `{id?, label, baseUrl, username, password?}` | 同上单条 server |
| `serverDelete` | `{id}` | `{}` |
| `list` | `{serverId, path}` | `[{name, path, folder, size, mtime, etag}]` |
| `mkdir` | `{serverId, path}` | `{}` |
| `move` | `{serverId, from, to}` | `{}`（重命名 = 同目录 move） |
| `copy` | `{serverId, from, to}` | `{}` |
| `delete` | `{serverId, paths[]}` | `{failed:[{path,error}]}` |
| `pickUpload` | `{serverId, dir}` | 选完文件后走事件 `uploadProgress`、`uploadDone` |
| `pickDownloadDir` | `{serverId, paths[]}` | 选目录后走事件 `downloadProgress`、`downloadDone` |

预览直链：`https://gridtray.invalid/raw/<serverId>/<路径各段 encodeURIComponent 用 / 连接>[/ 目录]`，支持 `Range`（音视频拖动）。

## 里程碑与状态
- [x] M0 工程骨架、桥、添加/测试/保存服务器、列目录；`android/build.sh` 编译签名通过（dist/GridTray-Android.apk）
- [x] M1 预览、上传、下载、新建/重命名/删除、移动/复制（前端选择目标目录 picker 已接）；浏览器 mock 验证通过，真机未验证
- [ ] M2 部分完成：多选、排序、列表/网格已做；缩略图缓存、虚拟列表、本机存储未做
- [x] M3 部分完成：对照 `docs/design/` 完成样式与交互（深浅色、空/错状态、骨架屏、底部弹层、长按多选、下拉刷新、边缘右滑返回）；见下方“设计稿对齐”
- [ ] 真机/模拟器端到端验证（桥、SAF、WebDAV 服务器、TLS、续航/流畅度）

## 设计稿对齐（v0.1）
已按 `docs/design/ui-spec.md` + `mockup.html` 实现并保持触控可用：
- 色板/token、文件类型配色（用逗号 RGB 变量 + `rgba(var(--c), .14)`，避开 WebView 111+ 空格语法）、56px 顶栏、64px 行、3 列网格、56px FAB 新建弹层
- 服务器页/欢迎页/编辑页（测试结果横幅、删除确认、密码显隐）、当前服务器弹层、服务器菜单
- 文件页：面包屑、选择顶栏 + 5 项操作栏、排序弹层（含升/降序）、移动/复制目标 picker、新建/重命名校验提示与重命名选主名、删除确认（列出名称、不可撤销）、空/错误/骨架状态
- 深色固定预览页（图片/文本/音视频/失败降级）、上传下载进度条、toast、长按 450ms（>8px 取消、轻微振动）、下拉刷新 >64px、左缘右滑返回 >72px
- 未实现（有意）：信任自签名证书开关（后端不支持 TLS 自定义信任，安全敏感）；预览自定义播放控件（用原生 controls）；面包屑按钮高度 44px（设计 40/32，为满足 ≥44px 触控区）；缩略图缓存/虚拟列表/手动主题切换

## 验证记录
- 本机无头 Chrome + `dev/mock.js`（`node dev/serve.js 5173`）覆盖：服务器增删改查与测试失败/认证失败/成功、目录浏览、网格/列表、排序升降序、长按多选、全选、新建（空/非法/同名校验）、重命名（校验/主名选择/执行）、删除（确认/执行）、移动/复制（picker 进入子目录/自身保护/执行）、上传/下载进度与完成、下拉刷新、右滑返回、预览（图片/文本/不支持格式 toast）、深浅色截图、各页面可点区域 ≥44px、无 JS 异常。
- Android 15（API 35，arm64）模拟器（`system-images;android-35;default;arm64-v8a`，`-gpu host`）验证：安装启动、欢迎页、添加服务器表单、WebMessagePort 桥、Keystore 保存并在重启后解密、真实 HTTP WebDAV 服务器的 `serverTest` PROPFIND（Basic 认证）、列目录、文本预览 `/raw/` GET、系统返回键关闭预览、网格切换。未验证：SAF 上传/下载、图片/音视频预览、Digest、HTTPS/TLS、API 26–34 真机。
- 已知修复：v0.1.0-alpha.1 启动即闪退——`CredentialStore` 原先在 `MainActivity` 字段初始化阶段（Activity 未 attach，Context 为空）调用 `getSharedPreferences` 触发 NPE；已移到 `onCreate` 中创建。alpha.2 起修复。
- 未验证风险：真机 WebView 版本兼容（JS/CSS）、SAF 上传下载、真实 WebDAV 服务器（MOVE/COPY/Digest/重定向/中文路径/证书错误）、大文件与弱网表现、振动。模拟器 `-gpu swiftshader_indirect` 下关闭预览后出现局部残影，切换 `-gpu host` 不再复现，判断为模拟器渲染问题，真机待观察。

## 环境
- 已安装：`/opt/homebrew/opt/openjdk@17`、`/opt/homebrew/share/android-commandlinetools`（platforms;android-35、build-tools;35.0.1）。
- 构建：`ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./android/build.sh` → `dist/GridTray-Android.apk`（已用 apksigner 验证 v2/v3）。

## 原型范围裁剪（v0.1）
- 只做 WebDAV；不做本机存储、SMB、多账号同步。
- 网格缩略图直接用原图直链（懒加载），本地缩略图缓存留给 M2。
- 上传/下载在 Activity 存活期内的线程池执行，不加前台服务。
- `android/web/index.html` 的 CSP meta 与 `MainActivity.CSP` 保持一致（meta 多 `connect-src data:` 供浏览器 mock 用；原生响应头更严格）。内联脚本禁止，样式仅允许 inline style 属性。

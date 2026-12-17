# GridTray（格屉）· 项目上下文

安卓文件管理器，管理本机存储与 WebDAV 远程文件。界面简洁、美观、易操作、高性能。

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
  - `LocalStore.java` 本机存储（伪 serverId `local`，操作与 WebDAV 同形）：权限、列目录、mkdir/move/copy/delete，路径限制在共享存储根内
  - `TiffDecoder.java` 纯 Java 基线 TIFF 解码（无压缩 / LZW / CCITT RLE & Group 3/4 传真（`FaxDecoder.java`）/ PackBits / Deflate，预测器 2；strip 或 tile；1-bit 双色、8/16-bit 灰度、8-bit RGB/CMYK、调色板；fill order 1/2）；无 Android 依赖，可在桌面 JVM 测（`dev/TiffDecoderTest.java`）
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
| `localInfo` | | `{granted, root, total, free}`（total/free 为共享存储字节数） |
| `localRequestAccess` | | 跳到系统授权页（11+ “所有文件访问”设置页；≤10 运行时权限弹窗），授权返回后走事件 `localAccess {granted, root}` |
| `checkUpdate` | `{includePrerelease}` | `{current, updateAvailable, latest: {version, name, url, prerelease, publishedAt} \| null}`；读取 GitHub releases Atom feed（`releases.atom`，避开未登录 API 限流）；预发布按标签含 `-` 识别 |
| `openUrl` | `{url}` | `{}`（仅 http/https，交系统浏览器打开；用于「前往下载」） |

本机存储用 `serverId: "local"` 复用 `list/mkdir/move/copy/delete`；预览直链 `/raw/local/<路径>`。`onResume` 也会发 `localAccess` 事件。

启动进入首页（`view: "home"`）：本机存储卡片（用量条、已用/剩余/总量、点击进入或授权）+ WebDAV 服务器列表 + 添加服务器；不再直接进入内部存储。
底部浮动标签栏切换 首页 / 本机 / 设置（`view: "settings"`：默认视图列表/网格、默认排序、关于）；首页、设置、文件浏览（含本机子目录与 WebDAV 服务器，非本机时不点亮任何项）都显示标签栏；多选、预览、编辑器、picker 时隐藏；文件页 FAB 始终位于标签栏之上。

预览直链：`https://gridtray.invalid/raw/<serverId>/<路径各段 encodeURIComponent 用 / 连接>[/ 目录]`，支持 `Range`（音视频拖动）。

## 里程碑与状态
- [x] M0 工程骨架、桥、添加/测试/保存服务器、列目录；`android/build.sh` 编译签名通过（dist/GridTray-Android.apk）
- [x] M1 预览、上传、下载、新建/重命名/删除、移动/复制（前端选择目标目录 picker 已接）；浏览器 mock 验证通过，真机未验证
- [ ] M2 部分完成：多选、排序、列表/网格已做；**本机存储（基础）** 已做：默认打开内部存储、权限引导、浏览/新建/重命名/移动/复制/删除/预览；缩略图缓存、虚拟列表未做
- [x] M3 部分完成：对照 `docs/design/` 完成样式与交互（深浅色、空/错状态、骨架屏、底部弹层、长按多选、下拉刷新、边缘右滑返回）；见下方“设计稿对齐”
- [ ] 真机/模拟器端到端验证（桥、SAF、WebDAV 服务器、TLS、续航/流畅度）

## 设计稿对齐（v0.1）
已按 `docs/design/ui-spec.md` + `mockup.html` 实现并保持触控可用：
- 色板/token、文件类型配色（用逗号 RGB 变量 + `rgba(var(--c), .14)`，避开 WebView 111+ 空格语法）、56px 顶栏、64px 行、3 列网格、56px FAB 新建弹层
- 服务器页/欢迎页/编辑页（测试结果横幅、删除确认、密码显隐）、当前服务器弹层、服务器菜单
- 文件页：面包屑、选择顶栏 + 5 项操作栏、排序弹层（含升/降序）、移动/复制目标 picker、新建/重命名校验提示与重命名选主名、删除确认（列出名称、不可撤销）、空/错误/骨架状态
- 深色固定预览页（图片/文本/音视频/失败降级）、上传下载进度条、toast、长按 450ms（>8px 取消、轻微振动）、下拉刷新 >64px、左缘右滑返回 >72px
- TIFF 预览（alpha.4）：`mimeOf` 把 `tif/tiff` 映射为 `image/tiff`；`/raw/` 对 TIFF（本机与 WebDAV）整体读入（≤128 MB）→ `TiffDecoder` → `Bitmap` → JPEG 85% 返回给页面；解码结果超过 400 万像素自动隔行抽样；前端图片类型加入 `tif/tiff`。alpha.6 补上 CCITT 传真（RLE / G3 T.4 / G4 T.6）、tile 分块、CMYK、fill order 2；仍不支持 JPEG 压缩、BigTIFF、分离通道、YCbCr、方向标记与透明通道；文件 >128 MB 或 OOM 返回对应中文原因（“文件过大（超过 128 MB）”/“图片过大，内存不足”）；解码失败返回 415，正文为 ≤80 字中文原因，前端 `img.onerror` 再取该正文并在降级页显示“无法预览：<原因>”，取不到时退回通用文案（alpha.7 已含此逻辑与原生 415 正文）
- 品牌与界面（alpha.6）：自适应图标（`gridtray.xml` → `gridtray_bg` 纯色 `#FFC629`、`gridtray_fg` 白色三层抽屉 54×54）；App 内 logo 同步换三层抽屉；主题从暖棕改为亮黄（`--accent #ffc629` 配深色字 `--on-accent`，新增 `--accent-fg` 作为浅底上的强调文字/图标色）；`docs/design/mockup.html` 与 `ui-spec.md` 已同步
- 面包屑紧凑化（alpha.5）：栏高 48→44、胶囊视觉 44→32（`::before` 画 32px 胶囊，按钮仍 44px 触控）、左右内边距 10→8、项间距 2→0；列表页与移动/复制 picker 共用样式
- 收藏与标签（alpha.10）：首页本机存储卡片下两个快捷入口「收藏」「标签」（显示数量）；收藏列表可点开（文件夹直接进入、文件跳到所在目录并打开预览）或点星标移除；标签列表按标签分组，点进去可看项目或点 × 移除该标签。入口：预览页顶部星标 + 标签按钮（标题副行显示 `#标签`）；长按多选操作栏加「收藏」（批量切换）与「标签」（仅选 1 项时可用，打开标签编辑弹层：已有标签 chips 可点选/取消，输入框新增多个标签，逗号/空格分隔，单个 ≤20 字、每个项目 ≤20 个标签）。数据存 `localStorage['gridtray.library']`：`favs[serverId|path]`、`tags[serverId|path] = {serverId, path, name, folder, tags[]}`；前端实现，无需原生桥改动。已知限制：按路径记录，重命名/移动后收藏与标签失效；服务器删除后条目仍在、点开提示服务器已不存在；清应用数据会丢失；无跨设备同步。
- 检查更新（alpha.9）：设置 → 更新；「更新通道」分 正式版（默认，仅无 `-` 后缀的标签）/ 含预发布（alpha/beta 等），选择存 `gridtray.prefs`；结果内联显示：发现新版本 → 「前往下载」经 `openUrl` 打开系统浏览器到发布页；无正式版时提示“暂无正式版发布”；离线/服务器错误显示原因。`UpdateChecker.java` 纯 Java 做 semver 比较与筛选（`v` 前缀、数字段、缺失补丁号、预发布排序），可在桌面 JVM 跑 `dev/UpdateCheckerTest.java`
- 未实现（有意）：信任自签名证书开关（后端不支持 TLS 自定义信任，安全敏感）；预览自定义播放控件（用原生 controls）；面包屑栏 44px、胶囊视觉 32px（按钮触控区 44×44，设计为 40/32，为满足 ≥44px 触控区）；缩略图缓存/虚拟列表/手动主题切换

## 验证记录
- 本机无头 Chrome + `dev/mock.js`（`node dev/serve.js 5173`）覆盖：服务器增删改查与测试失败/认证失败/成功、目录浏览、网格/列表、排序升降序、长按多选、全选、新建（空/非法/同名校验）、重命名（校验/主名选择/执行）、删除（确认/执行）、移动/复制（picker 进入子目录/自身保护/执行）、上传/下载进度与完成、下拉刷新、右滑返回、预览（图片/文本/不支持格式 toast）、深浅色截图、各页面可点区域 ≥44px、无 JS 异常。
- 本机存储（alpha.3，`dev/mock.js` 的 `localInfo`/`localRequestAccess` 恒返回已授权）：无服务器时欢迎页提供“浏览本机存储”与“添加 WebDAV 服务器”；有服务器时先列本机存储卡片；文件页根标题/面包屑为“内部存储”，隐藏上传/下载按钮；预览页无下载按钮；存储位置弹层本机不显示“编辑当前服务器”，WebDAV 下可切到本机；FAB 在本机直接开新建文件夹；复制/重命名/删除流程走通；各页面可点区域 ≥44px、无 JS 异常。
- Android 15（API 35，arm64）模拟器（`system-images;android-35;default;arm64-v8a`，`-gpu host`）验证：安装启动、欢迎页、添加服务器表单、WebMessagePort 桥、Keystore 保存并在重启后解密、真实 HTTP WebDAV 服务器的 `serverTest` PROPFIND（Basic 认证）、列目录、文本预览 `/raw/` GET、系统返回键关闭预览、网格切换。未验证：SAF 上传/下载、图片/音视频预览、Digest、HTTPS/TLS、API 26–34 真机。
- TIFF 解码自检 `dev/TiffDecoderTest.java`（208 项断言）：JDK ImageIO 写的 LZW / ZLib / Deflate / PackBits / CCITT RLE / G3 T.4 / G4 T.6 文件（含非 8 倍数宽度、长行距、全白全黑行、201×77 双色传真、1800 宽长行）、300×300 噪声图（LZW 表满与 ClearCode）、手工构造的文件（大小端、1-bit 双色两种光度、8/16-bit 灰度、调色板、RGBA、多 strip、tile 分块、CMYK、预测器 2 + zlib/裸 deflate）、大图降采样、非法文件/JPEG/缺 tile 长度/非双色传真拒绝；另用 macOS `tiffutil` 生成的 LZW+预测器文件与 `sips` 渲染结果逐像素比对一致（JDK ImageIO 读 tiffutil 文件有 29 像素偏差，sips 与我们的结果一致）；用 libtiff 4.7.2 `tiffcp` 生成一批变体（G3 1D/2D/填充位/strip/tile/lsb/1800 宽、G4 strip/多 strip/tile/lsb/大端/光度 1/1800 宽、tile PackBits）与 `sips` 逐像素比对一致（tile LZW 变体 `sips` 无法转换，仅自检）。模拟器（API 35）实测 alpha.7（sha256 `f859076e…`）本机与 WebDAV 真实文件：`照片/扫描件.tif`（1000×1400 CCITT G4 中文扫描件）1000×1400 正常显示、`照片/彩页.tif`（tile LZW 640×480）正常、`照片/坏压缩.tif`（JPEG 压缩 7）显示“无法预览：不支持的 TIFF 压缩方式（7）”、140 MB 文件显示“无法预览：文件过大（超过 128 MB）”，本机 ZIP 压缩 tile 正常，无 FATAL。注意：TIFF CCITT RLE（压缩 2）每行字节对齐且不带 EOL（JDK 与 `sips` 均如此）；传真“白”始终对应采样位 0，由光度标记决定显示黑白。
- 本机存储模拟器验证（API 35，`-gpu host`）：全新安装显示欢迎页（浏览本机存储 / 添加 WebDAV 服务器）；点“浏览本机存储”跳到系统“所有文件访问”授权页，开启后返回自动进入内部存储并列出真实目录（15 项）；进入 Download 预览 `gt-hello.txt`（`/raw/local/`）正常；FAB 新建文件夹、重命名、复制到子目录、删除均落到真实文件系统；强杀重启后直接打开内部存储、不再弹授权；存储位置弹层显示本机存储 + 管理服务器 + 添加服务器；logcat 无 FATAL。未验证：API 26–29 旧版权限流程、拒绝授权后的回退提示、大文件/大量文件、真机。
- 已知修复：v0.1.0-alpha.1 启动即闪退——`CredentialStore` 原先在 `MainActivity` 字段初始化阶段（Activity 未 attach，Context 为空）调用 `getSharedPreferences` 触发 NPE；已移到 `onCreate` 中创建。alpha.2 起修复。
- 检查更新自检 `dev/UpdateCheckerTest.java`（20 项断言）：版本比较（v 前缀、数字段、缺失补丁号、稳定版 > 同号预发布、alpha.10 > alpha.9、beta > alpha、rc > beta、build 元数据忽略）、预发布标签识别（`v0.1.0-alpha.8` 是、`v0.1.0` 否、`+build-1` 否）、筛选（仅正式版忽略预发布标签即使 prerelease 标志为 false、含预发布取最高）。模拟器（API 35）实测 alpha.9：正式版通道 → “暂无正式版发布”；含预发布通道 → 实网读取 GitHub Atom，显示“已是最新版本 当前版本 v0.1.0-alpha.9”；用临时低版本号（alpha.7）构建 → 显示“发现新版本 v0.1.0-alpha.8（WebDAV 保留底部栏 · 预发布版）”+「前往下载」，点击后系统浏览器打开发布页；飞行模式 → “检查更新失败 无法连接更新服务器，请检查网络”；通道选择写入 `gridtray.prefs`。未验证：真机 GitHub 连通性（部分网络可能无法访问 github.com）、GitHub 未登录浏览器访问频控（Atom feed 非 API，正常手动检查不受 60 次/小时 API 限额影响）。
- 收藏与标签模拟器验证（API 35，alpha.10 实装）：本机 `Download` 下文本文件预览页点星标收藏、输入 `工作, 重要 #工作` 保存为 `#工作 #重要`（自动去重、去 `#`）；长按多选 1 项/2 项检查操作栏：收藏批量添加与取消、「标签」在 2 项时禁用；长按收藏文件夹、在弹层点选已有标签 + 输入新标签可保存；首页计数随之更新，收藏列表点文件夹可进入 Download（底部栏保留）；标签列表显示计数，进入某标签后可点 × 移除该标签（标签无人使用后从列表消失）；强杀重启后收藏、标签与选中状态持久化；无 JS 异常。注：CDP `Page.captureScreenshot` 对 `#toast-root` 的合成层截图形变窄，实际设备 `screencap` 像素测量约 251px 正常（非界面缺陷）。
- 未验证风险：真机 WebView 版本兼容（JS/CSS）、SAF 上传下载、真实 WebDAV 服务器（MOVE/COPY/Digest/重定向/中文路径/证书错误）、大文件与弱网表现、振动。模拟器 `-gpu swiftshader_indirect` 下关闭预览后出现局部残影，切换 `-gpu host` 不再复现，判断为模拟器渲染问题，真机待观察。

## 环境
- 已安装：`/opt/homebrew/opt/openjdk@17`、`/opt/homebrew/share/android-commandlinetools`（platforms;android-35、build-tools;35.0.1）。
- 构建：`ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./android/build.sh` → `dist/GridTray-Android.apk`（已用 apksigner 验证 v2/v3）。

## 原型范围裁剪（v0.1）
- 本机存储只做基础管理（共享存储根 `Environment.getExternalStorageDirectory()`）；不做 SAF 目录选择、外置 SD、本机 ↔ WebDAV 互传（本机隐藏上传/下载）。
- 权限用 `MANAGE_EXTERNAL_STORAGE`（侧载原型；上架 Play 需改用 SAF）。Android 10 及以下走旧版 `READ/WRITE_EXTERNAL_STORAGE` + `requestLegacyExternalStorage`。
- 不做 SMB、多账号同步。
- 网格缩略图直接用原图直链（懒加载），本地缩略图缓存留给 M2。
- 上传/下载在 Activity 存活期内的线程池执行，不加前台服务。
- `android/web/index.html` 的 CSP meta 与 `MainActivity.CSP` 保持一致（meta 多 `connect-src data:` 供浏览器 mock 用；原生响应头更严格）。内联脚本禁止，样式仅允许 inline style 属性。

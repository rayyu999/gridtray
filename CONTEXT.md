# GridTray（格屉）· 项目上下文

安卓文件管理器，管理本机存储、WebDAV 与局域网 SMB 共享文件。界面简洁、美观、易操作、高性能。

## 关键决策
- 名称：GridTray / 格屉。包名 `io.github.rayyu999.gridtray`。
- 技术栈沿用 `photo-desk/android` 的做法：**Java + WebView 前端 + `build.sh`（aapt2 / javac / d8，无 Gradle、无 Kotlin）**。最低 Android 8.0（API 26），target 35。
- 前端是纯本地 HTML/CSS/JS 单页，无 CDN、无外部字体/图标库（内联 SVG）。与原生通过 WebMessagePort 传 JSON（见 `android/web/bridge.js`）。
- 性能原则：网络/解析/解码全在原生线程；WebView 只收 JSON 列表；目录一次只 `PROPFIND Depth: 1`；大文件流式不落内存；列表只渲染可视区。
- UI/UX 设计委托给 `claudeAgent/minimax-cn/MiniMax-M4[1m]`（high），产出在 `docs/design/`。前端按设计稿实现。

## 目录
- `android/` 安卓壳 + WebDAV / SMB 客户端（`src/io/github/rayyu999/gridtray/`）
  - `MainActivity.java` WebView、WebMessagePort 桥、`/raw/` 预览流代理、SAF 文件选择
  - `WebDavStore.java` 零依赖 RFC 4918 客户端（源自 photo-desk，补了 PUT/COPY/流式 GET/进度）；`Stream` 可由任意状态码/响应头/输入流构造，供 SMB 复用
  - `SmbClient.java` 零依赖纯 Java SMB 2.0.2/2.1 客户端（无 Android import）：NEGOTIATE + SPNEGO/NTLMv2 SESSION_SETUP + TREE_CONNECT，可选 SMB 2.x HMAC-SHA256 签名（响应校验 + 服务器要求时请求签名），CREATE/QUERY_DIRECTORY/READ/WRITE/CLOSE/SET_INFO（rename、delete）；`listDir/open(Range)/download/upload/mkdir/move/copy/delete`；`listShares(host,port,user,pass)` 连 `IPC$` 打开 `srvsvc` 命名管道，用 SMB2 WRITE/READ + DCE/RPC bind/request 调 `NetrShareEnum`（NDR 解析 Level 1）；`probeServerName` 只做 NEGOTIATE + NTLM Type1 从 Type2 target info 读 NetBIOS/DNS 计算机名（无需凭据、失败返回空）；`SmbCrypto.java` 手写 MD4、HMAC-MD5/SHA-256、NTLMv2、SPNEGO DER，`parseType2` 提取 `serverName`（MsvAvNbComputerName 优先，否则 MsvAvDnsComputerName）；`SmbStore.java` 为 `CredentialStore.Server` 适配层，供 MainActivity 按 `server.type` 分发。桌面测试 `dev/SmbClientTest.java`（51 项单测 + 连真实 SMB 服务器共 83 项检查）
  - `LanScanner.java` 局域网扫描（纯 Java，无 Android import）：`NetworkInterface` 取活动非虚拟网卡的私有 IPv4 /24 子网（跳过 lo/tun/ppp/rmnet/ccmni/dummy/p2p/v4-、link-local；最多 4 个子网），48 线程并发 TCP 连接 445（300ms，整体 15s 预算），对开放主机 `SmbClient.listShares` 枚举共享（过滤非磁盘与 `IPC$`；失败回退 `probeServerName` 取设备名），按 IP 排序返回 `{host,name,shares:[{name,remark}]}`；桌面测试 `dev/LanScannerTest.java`
  - `LocalStore.java` 本机存储（伪 serverId `local`，操作与 WebDAV 同形）：权限、列目录、mkdir/move/copy/delete，路径限制在共享存储根内
  - `TiffDecoder.java` 纯 Java 基线 TIFF 解码（含远程无压缩 TIFF 抽样行缩略图 `sample/fetchRows/decode`；无压缩 / LZW / CCITT RLE & Group 3/4 传真（`FaxDecoder.java`）/ PackBits / Deflate，预测器 2；strip 或 tile；1-bit 双色、8/16-bit 灰度、8/16-bit RGB（RGBA 忽略 alpha）、8-bit CMYK、调色板；fill order 1/2；16-bit RGB 支持预测器 2）；无 Android 依赖，可在桌面 JVM 测（`dev/TiffDecoderTest.java`）
  - `CredentialStore.java` 连接配置（`type`: `webdav` 默认 / `smb`；旧数据无 `type` 按 `webdav`）+ Keystore AES-GCM 加密密码（源自 photo-desk）
  - `RemoteEntry.java` 目录项与路径工具（源自 photo-desk）
  - `web/` 前端（`bridge.js`、`index.html`、`app.js`、`style.css`）
- `docs/design/` UI 设计稿（`ui-spec.md`、`mockup.html`）

## 桥接协议（WebMessagePort，JSON）
请求：`{rid, action, ...}`；响应：`{rid, ok:true, data}` 或 `{rid, ok:false, error}`；原生主动事件：`{event, ...}`。

| action | 参数 | 返回 data |
|---|---|---|
| `serversList` | | `[{id,label,baseUrl,username,hasPassword,type}]`（`type`: `webdav` \| `smb`） |
| `serverTest` | `{type?, baseUrl, username, password?, id?}` | `{ok:true}`（失败走 error；`webdav` 列根目录，`smb` 连接并 TREE_CONNECT + 列根） |
| `serverSave` | `{id?, type?, label, baseUrl, username, password?}` | 同上单条 server（未传 `type` 时编辑沿用原类型、新建为 `webdav`） |
| `serverDelete` | `{id}` | `{}` |
| `lanScan` | `{username?, password?, id?}` | `[{host, name, shares: [{name, remark}]}]`；扫描当前局域网子网 SMB 主机；未传 `password` 且带 `id`（编辑已有 SMB 连接）时沿用已保存的密码/用户名；无可用局域网或失败走 error |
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
| `downloadUpdate` | `{version}` | `{version}`；下载 `https://github.com/rayyu999/gridtray/releases/download/<version>/GridTray-Android.apk` 到 `filesDir/update/GridTray-Android.apk`（期间发事件 `updateProgress {done, total}`），完成后经 `UpdateProvider`（`content://io.github.rayyu999.gridtray.update/GridTray-Android.apk`，只读）调起系统安装界面（ACTION_VIEW，application/vnd.android.package-archive + FLAG_GRANT_READ_URI_PERMISSION）；未授予「安装未知应用」时跳设置页并返回错误；需 `REQUEST_INSTALL_PACKAGES` 权限 |
| `openUrl` | `{url}` | `{}`（仅 http/https，交系统浏览器打开；用于「前往下载」） |

本机存储用 `serverId: "local"` 复用 `list/mkdir/move/copy/delete`；预览直链 `/raw/local/<路径>`。`onResume` 也会发 `localAccess` 事件。远程连接（`webdav`/`smb`）的所有 action 按 `server.type` 分发到 `WebDavStore`/`SmbStore`，前端 bridge 协议不变。

SMB 地址：`smb://host[:port]/share[/子目录]`、`\\host\share...`、`//host/share...`、`host/share`；规范化为 `smb://host[:port]/share[/子目录]`（默认 445 省略），默认显示名称取共享名。局域网扫描只探测默认 445 端口；共享列表经 `IPC$` 的 `srvsvc` DCE/RPC `NetrShareEnum`（SMB2 命名管道 WRITE/READ），匿名/来宾可枚举时直接显示共享，服务器拒绝时显示设备（名称来自 NTLM Type2 target info）并回填 `smb://主机/` 由用户补共享名；扫描会把编辑器里已填的用户名/密码（或编辑已有连接时的已存凭据）用于枚举共享。SMB 错误均为中文：账号/密码错误、共享不存在或无权访问、无法连接局域网共享（超时/拒绝/解析失败）、无权限、文件被占用、目标已存在、文件夹不为空、服务器不支持此操作。

启动进入首页（`view: "home"`）：本机存储卡片（用量条、已用/剩余/总量、点击进入或授权）+「连接」列表（WebDAV 与局域网 SMB，卡片副行显示 `SMB · 主机/共享名` 或主机名，以及用户名）+「添加连接」；不再直接进入内部存储。全站文案统一称「连接」（不再只写 WebDAV 服务器）。
底部浮动标签栏切换 首页 / 本机 / 设置（`view: "settings"`：默认视图列表/网格、默认排序、隐藏文件显示（隐藏/显示，默认隐藏）、检查更新、关于）；首页、设置、文件浏览（含本机子目录与 WebDAV 服务器，非本机时不点亮任何项）都显示标签栏；多选、预览、编辑器、picker 时隐藏；文件页 FAB 始终位于标签栏之上。

预览直链：`https://gridtray.invalid/raw/<serverId>/<路径各段 encodeURIComponent 用 / 连接>[/ 目录]`，支持 `Range`（音视频拖动）。注意 WebView 的拦截读取器（`InputStreamReader::Seek`）会按请求的 `Range` 对返回流再 `skip(start)` 并把 `available()` 当 `Content-Length`：因此 206 响应体不能从 0 开始，且不能显式再传 `Content-Length`（否则 WebView 会拼出 `0, N`）。`MainActivity.RangePrefixStream` 为 206 响应补 `start` 个只被 `skip()` 消费的假前缀字节，并让 `available()` 返回范围总长（>2GB 时返回 0 跳过校验）；本地/远程 206 都走同一包装；输入流需实现 `available()`（`LimitedInputStream`、`WebDavStore.FixedLengthInputStream`、`SmbClient.ReadBody`）。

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
- 局域网连接 / 统一「连接」（alpha.11）：首页、编辑器、弹层、删除确认、toast 与关于页统一用「连接」；添加/编辑连接顶部有「连接类型」切换（WebDAV / 局域网共享 (SMB)），切换类型保留已填草稿（含密码）；SMB 地址字段为「共享地址」、用户名提示「留空则匿名或来宾访问」「域账号可写作 域\用户名」、显示名称默认共享名；`hostOf` 支持 `smb://` 展示主机+共享路径；`connectionError` 识别 SMB 凭据/连接错误。后端见 `SmbClient/SmbCrypto/SmbStore`，未引入第三方 jar；仅实现 SMB 2.0.2/2.1（不支持 SMB3.x 的 KDF/加密，不提供 SMB1），NTLMv2 或 guest，签名可选/按服务器要求启用；copy 无服务器端复制（流式递归），上传截断覆盖、移动不覆盖。
- 显示隐藏文件（alpha.12）：设置 → 浏览 → 「隐藏文件」分段按钮（隐藏 / 显示，默认隐藏），存 `gridtray.prefs.showHidden`（与 layout/sort/prerelease 同存 localStorage）；`visibleEntries()` 在 `loadList`/`refreshList`/picker 列表处过滤以 `.` 开头的名称（本机、WebDAV、SMB 统一处理；仅前端过滤，bridge 协议与原生不改）；收藏/标签中已记录的项目不受影响。未覆盖 Windows 隐藏属性（SMB 不返回该属性）。
- 应用内更新下载（alpha.15）：设置 → 检查更新发现新版本后按钮改为「下载并安装」，`downloadUpdate` 在应用内下载 APK（打开时发 `updateProgress`，设置页显示百分比与大小），完成后调起系统安装确认（安装仍需用户在系统弹窗确认，这是 Android 限制）；若「安装未知应用」未允许则跳到该应用的系统设置页并提示返回后重试；下载失败显示原因并提供「用浏览器打开」兜底（`openUrl`）。`UpdateProvider.java` 为自写只读 ContentProvider（无第三方库），Manifest 增加 `REQUEST_INSTALL_PACKAGES` 与 provider。
- 检查更新（alpha.9）：设置 → 更新；「更新通道」分 正式版（默认，仅无 `-` 后缀的标签）/ 含预发布（alpha/beta 等），选择存 `gridtray.prefs`；结果内联显示：发现新版本 → 「前往下载」经 `openUrl` 打开系统浏览器到发布页；无正式版时提示“暂无正式版发布”；离线/服务器错误显示原因。`UpdateChecker.java` 纯 Java 做 semver 比较与筛选（`v` 前缀、数字段、缺失补丁号、预发布排序），可在桌面 JVM 跑 `dev/UpdateCheckerTest.java`
- 局域网扫描（alpha.18）：SMB 连接编辑器顶部新增「扫描局域网」按钮与结果面板（`LanScanner` + bridge `lanScan`）：扫描本机 /24 子网 TCP 445 → `SmbClient.listShares`（`IPC$` + `srvsvc` 管道 + DCE/RPC bind/NetrShareEnum，NDR Level 1 解析）枚举共享，失败时 `probeServerName` 从 NTLM Type2 AV 对取主机名；点共享行回填 `smb://主机/共享名`（显示名称为空时填设备名）并滚动到地址栏，点无共享设备回填 `smb://主机/` 并聚焦地址栏；扫描中按钮禁用显示转圈，失败/无结果有提示；凭据说明写进按钮下方。前端只对 SMB 类型显示扫描区，切换类型清空结果。
- 未实现（有意）：信任自签名证书开关（后端不支持 TLS 自定义信任，安全敏感）；面包屑栏 44px、胶囊视觉 32px（按钮触控区 44×44，设计为 40/32，为满足 ≥44px 触控区）；缩略图缓存/虚拟列表/手动主题切换

## 验证记录
- 本机无头 Chrome + `dev/mock.js`（`node dev/serve.js 5173`）覆盖：服务器增删改查与测试失败/认证失败/成功、目录浏览、网格/列表、排序升降序、长按多选、全选、新建（空/非法/同名校验）、重命名（校验/主名选择/执行）、删除（确认/执行）、移动/复制（picker 进入子目录/自身保护/执行）、上传/下载进度与完成、下拉刷新、右滑返回、预览（图片/文本/不支持格式 toast）、深浅色截图、各页面可点区域 ≥44px、无 JS 异常。
- 本机存储（alpha.3，`dev/mock.js` 的 `localInfo`/`localRequestAccess` 恒返回已授权）：无服务器时欢迎页提供“浏览本机存储”与“添加 WebDAV 服务器”；有服务器时先列本机存储卡片；文件页根标题/面包屑为“内部存储”，隐藏上传/下载按钮；预览页无下载按钮；存储位置弹层本机不显示“编辑当前服务器”，WebDAV 下可切到本机；FAB 在本机直接开新建文件夹；复制/重命名/删除流程走通；各页面可点区域 ≥44px、无 JS 异常。
- Android 15（API 35，arm64）模拟器（`system-images;android-35;default;arm64-v8a`，`-gpu host`）验证：安装启动、欢迎页、添加服务器表单、WebMessagePort 桥、Keystore 保存并在重启后解密、真实 HTTP WebDAV 服务器的 `serverTest` PROPFIND（Basic 认证）、列目录、文本预览 `/raw/` GET、系统返回键关闭预览、网格切换。未验证：SAF 上传/下载、图片/音视频预览、Digest、HTTPS/TLS、API 26–34 真机。
- TIFF 解码自检 `dev/TiffDecoderTest.java`（208 项断言）：JDK ImageIO 写的 LZW / ZLib / Deflate / PackBits / CCITT RLE / G3 T.4 / G4 T.6 文件（含非 8 倍数宽度、长行距、全白全黑行、201×77 双色传真、1800 宽长行）、300×300 噪声图（LZW 表满与 ClearCode）、手工构造的文件（大小端、1-bit 双色两种光度、8/16-bit 灰度、调色板、RGBA、多 strip、tile 分块、CMYK、预测器 2 + zlib/裸 deflate）、大图降采样、非法文件/JPEG/缺 tile 长度/非双色传真拒绝；另用 macOS `tiffutil` 生成的 LZW+预测器文件与 `sips` 渲染结果逐像素比对一致（JDK ImageIO 读 tiffutil 文件有 29 像素偏差，sips 与我们的结果一致）；用 libtiff 4.7.2 `tiffcp` 生成一批变体（G3 1D/2D/填充位/strip/tile/lsb/1800 宽、G4 strip/多 strip/tile/lsb/大端/光度 1/1800 宽、tile PackBits）与 `sips` 逐像素比对一致（tile LZW 变体 `sips` 无法转换，仅自检）。模拟器（API 35）实测 alpha.7（sha256 `f859076e…`）本机与 WebDAV 真实文件：`照片/扫描件.tif`（1000×1400 CCITT G4 中文扫描件）1000×1400 正常显示、`照片/彩页.tif`（tile LZW 640×480）正常、`照片/坏压缩.tif`（JPEG 压缩 7）显示“无法预览：不支持的 TIFF 压缩方式（7）”、140 MB 文件显示“无法预览：文件过大（超过 128 MB）”，本机 ZIP 压缩 tile 正常，无 FATAL。注意：TIFF CCITT RLE（压缩 2）每行字节对齐且不带 EOL（JDK 与 `sips` 均如此）；传真“白”始终对应采样位 0，由光度标记决定显示黑白。
- 本机存储模拟器验证（API 35，`-gpu host`）：全新安装显示欢迎页（浏览本机存储 / 添加 WebDAV 服务器）；点“浏览本机存储”跳到系统“所有文件访问”授权页，开启后返回自动进入内部存储并列出真实目录（15 项）；进入 Download 预览 `gt-hello.txt`（`/raw/local/`）正常；FAB 新建文件夹、重命名、复制到子目录、删除均落到真实文件系统；强杀重启后直接打开内部存储、不再弹授权；存储位置弹层显示本机存储 + 管理服务器 + 添加服务器；logcat 无 FATAL。未验证：API 26–29 旧版权限流程、拒绝授权后的回退提示、大文件/大量文件、真机。
- 已知修复：v0.1.0-alpha.1 启动即闪退——`CredentialStore` 原先在 `MainActivity` 字段初始化阶段（Activity 未 attach，Context 为空）调用 `getSharedPreferences` 触发 NPE；已移到 `onCreate` 中创建。alpha.2 起修复。
- 检查更新自检 `dev/UpdateCheckerTest.java`（20 项断言）：版本比较（v 前缀、数字段、缺失补丁号、稳定版 > 同号预发布、alpha.10 > alpha.9、beta > alpha、rc > beta、build 元数据忽略）、预发布标签识别（`v0.1.0-alpha.8` 是、`v0.1.0` 否、`+build-1` 否）、筛选（仅正式版忽略预发布标签即使 prerelease 标志为 false、含预发布取最高）。模拟器（API 35）实测 alpha.9：正式版通道 → “暂无正式版发布”；含预发布通道 → 实网读取 GitHub Atom，显示“已是最新版本 当前版本 v0.1.0-alpha.9”；用临时低版本号（alpha.7）构建 → 显示“发现新版本 v0.1.0-alpha.8（WebDAV 保留底部栏 · 预发布版）”+「前往下载」，点击后系统浏览器打开发布页；飞行模式 → “检查更新失败 无法连接更新服务器，请检查网络”；通道选择写入 `gridtray.prefs`。未验证：真机 GitHub 连通性（部分网络可能无法访问 github.com）、GitHub 未登录浏览器访问频控（Atom feed 非 API，正常手动检查不受 60 次/小时 API 限额影响）。
- 收藏与标签模拟器验证（API 35，alpha.10 实装）：本机 `Download` 下文本文件预览页点星标收藏、输入 `工作, 重要 #工作` 保存为 `#工作 #重要`（自动去重、去 `#`）；长按多选 1 项/2 项检查操作栏：收藏批量添加与取消、「标签」在 2 项时禁用；长按收藏文件夹、在弹层点选已有标签 + 输入新标签可保存；首页计数随之更新，收藏列表点文件夹可进入 Download（底部栏保留）；标签列表显示计数，进入某标签后可点 × 移除该标签（标签无人使用后从列表消失）；强杀重启后收藏、标签与选中状态持久化；无 JS 异常。注：CDP `Page.captureScreenshot` 对 `#toast-root` 的合成层截图形变窄，实际设备 `screencap` 像素测量约 251px 正常（非界面缺陷）。
- SMB 自检与验证（alpha.11）：`dev/SmbClientTest.java` 桌面 JVM — 38 项单测（MD4、NT hash、RFC 4231 HMAC-SHA256、impacket 生成的 NTLMv2 固定向量、Type2 解析、SPNEGO DER、FILETIME、SMB URL 解析/拒绝非法输入）+ 70 项集成检查（连 impacket `smbserver.py` 真实协议对端，凭据模式/无认证来宾模式/强制签名包装三种服务端均通过：mkdir 冲突、上传 200 KB 与 0 字节与中文空格名、覆盖截断、列目录、move/重命名/拒绝覆盖、copy 文件/递归目录/拒绝覆盖、open 全量/各种 Range/416/空文件、download、baseUrl 子目录、错误映射、递归删除；强制签名模式 impacket 侧独立校验入站请求签名 305 次全部 OK 且客户端校验全部响应签名；错误密码/坏共享/拒绝连接中文提示）。模拟器（API 35，alpha.11 APK）实测：首页显示「连接」「还没有添加连接」；添加 SMB 连接（10.0.2.2:4450 映射宿主机 impacket）→ 测试连接成功 → 保存；卡片显示 `SMB · 10.0.2.2:4450/emu · testuser`；浏览目录、文本预览、图片预览（/raw 流式）、新建文件夹、bridge 走 copy/move/delete 递归、错误密码显示「认证失败 / SMB 账号或密码错误，请检查凭据」、坏共享显示「连接失败 / 共享不存在或无权访问：nope」、拒绝连接提示、非法地址与空地址校验、编辑连接草稿保留与重试、已有 WebDAV 连接（真实 HTTP 测试服务）列目录/文本/TIFF 预览无回归、强杀重启后连接与密码仍可用；logcat 无 FATAL。未在模拟器验证：SAF 上传/下载（桌面集成已覆盖底层流）、真实 Windows/Samba/NAS 服务器、SMB 3.x 服务器、超过 64 KB 单目录（QUERY_DIRECTORY 分页 STATUS_BUFFER_OVERFLOW）。
- 隐藏文件模拟器验证（API 35，alpha.12 APK）：设置页出现「隐藏文件 隐藏 / 显示」且默认「隐藏」；本机 `Download/gt-hid` 含 `.env`、`.secret/`、`sub/`、`visible.txt`：默认列表只显示 `sub`、`visible.txt`（计数 2 项）；切到「显示」后列出 `.secret`、`sub`、`.env`、`visible.txt`（4 项）；强杀重启后仍为「显示」并列出隐藏项；切回「隐藏」写入 `showHidden:false`；logcat 无 FATAL。
- TIFF 16-bit RGB（alpha.13，针对扫描仪 16 位 TIFF）：`TiffDecoder` 新增颜色模式 2、每通道 16 位（3/4 通道，保留高字节，alpha 忽略）并修正 16 位预测器 2 按通道步长还原（之前只按单通道处理）；`dev/TiffDecoderTest.java` 236 项通过（新增 16-bit RGB LE/BE、RGBA、预测器 2 + Deflate 16-bit RGB LE/BE 用例）。模拟器（API 35，alpha.13 APK）实测本机 200×120 16-bit RGB TIFF（LE 无压缩、LE Deflate+预测器 2）预览解码为 200×120 显示正常；无 FATAL。未验证：用户实际的 87 MB 扫描件、12-bit 打包、JPEG 压缩 TIFF。
- TIFF 网格缩略图（alpha.14）：网格视图缩略图改为请求 `/raw/...?thumb=1`，原生 `tiffRaw(..., thumb=true)` 用 `TiffDecoder.decode(bytes, 360_000)` 小尺寸抽样（JPEG 80%）并加全局锁串行解码（之前网格并发加载多张 87 MB TIFF 时各自整文件读入 86 MB，超过 200 MB 堆限制 OOM → 全部 415 占位）。预览路径仍为全尺寸（≤4M 像素、JPEG 85%）。`dev/TiffDecoderTest.java` 239 项通过（新增缩略图像素上限用例）；模拟器（API 35，alpha.14 APK）实测本机 6 个 86 MB 16-bit RGB TIFF 网格视图 2 秒内全部显示 572 宽缩略图，无 OOM/FATAL。注意：网格缩略图仍需下载/读取整个 TIFF 文件，网络连接上的大文件首屏会慢；`shortcut:` 缓存留给以后。
- 远程 TIFF 网格缩略图（alpha.16）：根因是远程缩略图每个都要整文件下载（如 6 个 86 MB 扫描件 = 516 MB）且原全局 `tiffLock` 把下载也串行化，首屏要几十秒到几分钟。改动：`WebDavStore.RangeReader`（保持连接的分段读取，Basic auth，无跳转/Digest/分块体时抛错回退）与 `SmbClient.RangeReader`（同一 SMB 打开句柄按偏移 READ）；`TiffDecoder.sample(Source, maxPixels)` 解析 TIFF 头（支持无压缩、strip、非调色板/非双色的 8/16 位灰度、RGB/RGBA、8 位 CMYK，预测器 1/2），`fetchRows()` 只按 `step` 行区间读取抽样行（86 MB 4000×3600 16-bit RGB 读 12 MB、515 个区间），`decode(rows)` 用合成小 TIFF 复用现有解码器；解码仍在 `tiffLock` 内串行，但下载/取行在锁外（`tiffDownloads` 3 并发，仅持抽样行约 12 MB/张）；抽样 TIFF 缩略图写入 `cacheDir/tiff-thumbs`（key 为 `serverId|path` 的 SHA-256），全尺寸预览解码后也顺手写入缩略图缓存；预览开始会递增 `previewEpoch`，中止仍在进行中的网格缩略图取样/整文件下载，避免抢带宽；不支持 Range、压缩或分块 TIFF 回退到整文件下载到 `cacheDir/tiff-tmp` 后再解码（临时文件随后删除）。`dev/TiffDecoderTest.java` 1057 项通过（新增 8 组大小端/预测器/8 与 16 位抽样读取逐像素与全量解码一致 + 读取量 < 全文件 1/3，压缩/分块返回 null）。模拟器（API 35）实测 6 个 86 MB TIFF：WebDAV 新连接首屏 6 张约 8–9 秒全部显示（之前约 54 秒串行），重进目录 0.8 秒全出缓存；立即点开预览时其它网格缩略图被中止，预览约 12 秒加载，返回后该张立即显示（预览生成缩略图缓存），其余约 8 秒补齐；SMB（impacket 宿主机服务）新连接首屏约 8.6 秒全部显示；logcat 无 FATAL/OOM。未验证：真实 NAS/公网 WebDAV 的 Range 支持与延迟、Digest 认证/重定向服务器上的抽样（会回退整文件下载）、真机内存与弱网表现；缩略图缓存不自动淘汰。
- 应用内更新验证（alpha.15）：模拟器（API 35）实测临时 alpha.13 测试包 → 检查更新（含预发布）发现 `v0.1.0-alpha.14` → 拒绝「安装未知应用」时：下载到 `filesDir/update/GridTray-Android.apk` 后跳到系统 `ManageAppExternalSourcesActivity` 并内联提示「请在系统设置中允许 GridTray 安装应用，返回后重试」+「用浏览器打开」兜底；允许后再次点击 → 下载进度事件 → 弹出系统安装确认（Do you want to update this app?）→ 点 UPDATE 成功覆盖安装到 alpha.14；logcat 无 FATAL。未验证：正式版（非预发布）通道在实网的下载、无网络/断网中断下载、Android 8–14 的安装权限页差异、非 GitHub 网络环境下的可用性（已有浏览器兜底）。
- 视频播放器（alpha.17）：根因是 WebView 拦截读取器二次应用 Range：`/raw/` 返回的 206 流已从 `start` 开始，WebView 又按请求 `Range` 跳过 `start` 字节，导致 seek 时返回错位/空 body 或 416，视频反复重试同一 Range 请求后报“无法播放”；且 `Content-Length` 响应头与 `available()` 被 WebView 合并成 `0, N`。修复：`MainActivity.RangePrefixStream` 假前缀跳过 + `available()` 提供范围长度，去掉显式 `Content-Length`，`LimitedInputStream`/`WebDavStore.FixedLengthInputStream`/`SmbClient.ReadBody` 补 `available()`；本地与 WebDAV/SMB 的 206 统一生效。播放器改为自定义控件（`app.js` `bindVideo` / `style.css` `.pv-player`）：视频区铺满顶栏下方全黑画布（`object-fit: contain`），底部进度条 + 当前/总时长 + 静音 + 全屏，中央播放/暂停圆钮，缓冲转圈，播放 2.8 秒后控件自动隐藏，点视频切换控件；全屏为 WebView 内固定定位铺满（`pv-fs`，不依赖原生 `WebChromeClient`，系统返回键先退出全屏）；收藏改为就地更新按钮不重建 DOM，标签弹层/渲染会保存并恢复播放位置、播放状态、静音与全屏；`setMediaPlaybackRequiresUserGesture(false)` 让恢复播放不被手势策略拦截。模拟器（API 35，WebView 124，WebDAV 测试服务 + 本机文件，4.4 MB 1600×756 H.264/AAC mp4）实测：`fetch` 各 Range（`0-1023`、`1000-1999`、`999-1999`、`2490368-`、`-1024`）状态/长度/字节逐位一致（修复前 `content-length: 0, N`、错位一倍 start）；本机与远程预览均正常播放、触摸拖动进度条 seek（如 75%→0:26、拖到 90%→0:32）、播放/暂停、静音、全屏（顶栏被覆盖，返回键退出全屏留在预览）、收藏不断播、标签弹层打开/关闭后从原位置继续播放、旋转横屏布局正常；无 JS 异常与 FATAL；`TiffDecoderTest` 1057、`SmbClientTest` 38 单测、`UpdateCheckerTest` 20 通过。未验证：SMB 连接上的视频（底层 Range/available 同路径，桌面集成需 impacket 未重跑）、真机弱网/2GB 以上文件、iOS 风格画中画/后台播放。
- 局域网扫描验证（alpha.18）：桌面 JVM `dev/SmbClientTest.java` 51 项单测（新增 13 项：Type2 服务器名提取、`shareEnumStub` 与 impacket 抓包逐字节一致、`checkBindAck` 接受/结果拒绝/bind_nak、impacket 响应 stub 解析 4 个共享与截断拒绝）；连 impacket 集成共 83 项通过（原 70 项无回归）；`dev/LanScannerTest.java` 10 项（含 impacket `smbserver` 4450 端口实测：探测到设备、主机名从 NTLM target info 解析、枚举 EMU/PUB 共享并过滤 IPC$、匿名扫描、非 SMB 开放端口返回空共享设备）；模拟器（API 35，`adb root` + `adb reverse tcp:445 tcp:4450` 映射宿主机 impacket，便于扫描发现 10.0.2.15/16）实测：添加连接 → 局域网共享 (SMB) → 扫描局域网约 1.9 秒列出两台设备及 EMU/PUB/PRIV$ 共享与备注 → 点 EMU 回填 `smb://10.0.2.15/EMU`、显示名 NICLDMQG → 测试连接成功 → 保存后首页新卡片显示 `SMB · 10.0.2.15/EMU`；无共享设备点击路径（注入行验证回填 `smb://192.168.1.50/`、显示名 PC-OLD、聚焦地址栏）；飞行模式断网扫描显示「扫描失败 / 没有检测到局域网连接，请先连接 Wi-Fi」，恢复网络后重新扫描正常；带 `id` 不带 `password` 的 `lanScan` 走已存凭据正常返回。未验证：真实 Windows/Samba/NAS 的 srvsvc 共享枚举与匿名被拒路径（impacket 接受任意凭据；Windows 默认禁匿名枚举时仅显示设备）、IPv6/多网卡/跨网段与 254 台以上主机、真实 Wi-Fi 下 254 个不存在主机的 AP 延迟（15s 总预算会截断）。
- 未验证风险：真机 WebView 版本兼容（JS/CSS）、SAF 上传下载、真实 WebDAV 服务器（MOVE/COPY/Digest/重定向/中文路径/证书错误）、大文件与弱网表现、振动。模拟器 `-gpu swiftshader_indirect` 下关闭预览后出现局部残影，切换 `-gpu host` 不再复现，判断为模拟器渲染问题，真机待观察。

## 环境
- 已安装：`/opt/homebrew/opt/openjdk@17`、`/opt/homebrew/share/android-commandlinetools`（platforms;android-35、build-tools;35.0.1）。
- 构建：`ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./android/build.sh` → `dist/GridTray-Android.apk`（已用 apksigner 验证 v2/v3）。

## 原型范围裁剪（v0.1）
- 本机存储只做基础管理（共享存储根 `Environment.getExternalStorageDirectory()`）；不做 SAF 目录选择、外置 SD、本机 ↔ WebDAV 互传（本机隐藏上传/下载）。
- 权限用 `MANAGE_EXTERNAL_STORAGE`（侧载原型；上架 Play 需改用 SAF）。Android 10 及以下走旧版 `READ/WRITE_EXTERNAL_STORAGE` + `requestLegacyExternalStorage`。
- SMB 仅做 v0.1 基本局域网共享：SMB 2.0.2/2.1 NTLMv2（含 `域\用户名`）或 guest，不做 SMB1、SMB 3.x 协商/加密、NTLMv1、Kerberos、DFS、服务器端 copy、符号链接/备用数据流、多账号同步。
- 网格缩略图直接用原图直链（懒加载），本地缩略图缓存留给 M2。
- 上传/下载在 Activity 存活期内的线程池执行，不加前台服务。
- `android/web/index.html` 的 CSP meta 与 `MainActivity.CSP` 保持一致（meta 多 `connect-src data:` 供浏览器 mock 用；原生响应头更严格）。内联脚本禁止，样式仅允许 inline style 属性。

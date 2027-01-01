# 哔哩终端（BiliClient）维修增强版交接文档

本文档用于后续维护者快速了解仓库、当前版本、构建安装方式、重点修改和待处理事项。

## 一、仓库与发布信息

| 项目 | 信息 |
| --- | --- |
| 上游源项目 | <https://gitee.com/RobinNotBad/BiliClient> |
| 上游 Git 地址 | `https://gitee.com/RobinNotBad/BiliClient.git` |
| 上游基线分支 | `develop` |
| 上游基线提交 | `f2b1aca5b179b57b426503773722f75637b6c785` |
| 当前 GitHub 仓库 | <https://github.com/sbsbsbdj/biliclient> |
| GitHub Git 地址 | `https://github.com/sbsbsbdj/biliclient.git` |
| GitHub 维护分支 | `main`、`develop` |
| 许可证 | GNU General Public License v3.0 |
| 本地当前分支 | `develop` |
| 本地当前版本 | `v2.9.7-repair.21`，`versionCode 20261230` |
| 本地当前提交 | `80fc256f fix: harden profile loading against verification pages` |

### 当前发布状态

根据本地 GitHub 远程跟踪引用：

- GitHub `main` 和 `develop` 当前停留在 `dce51212`，对应 `v2.9.7-repair.14`。
- 本地 `develop` 已到 `80fc256f`，工作区包含尚未提交、尚未推送的 `v2.9.7-repair.21` 修改。
- 本地 `develop` 相对 Gitee `origin/develop` 领先 14 个提交。
- 推送前应先执行 `git fetch github` 并核对远端最新提交，避免覆盖其他维护者的改动。

已发布 Release：

- 版本：`v2.9.7-repair.14`
- 页面：<https://github.com/sbsbsbdj/biliclient/releases/tag/v2.9.7-repair.14>
- 唯一发布附件：`BiliTerminal-download-cache-side-by-side-debug.apk`
- 下载地址：<https://github.com/sbsbsbdj/biliclient/releases/download/v2.9.7-repair.14/BiliTerminal-download-cache-side-by-side-debug.apk>
- 大小：`15,085,928` 字节
- SHA-256：`59C0748B37C16AFB33EC970219E0BD51A0B3C6EFC4CE7B82AB42AC9819F5F72A`

本地已构建但尚未提交、尚未发布到 GitHub 的 `repair.21` APK：

- 路径：`deliverables/BiliTerminal-download-cache-side-by-side-debug.apk`
- 大小：`15,128,635` 字节
- SHA-256：`E215EAAC49F607561724E5CCBEC3B812DB5CE4304AF879E02C9D42D8AB7EF849`
- 包名：`com.RobinNotBad.BiliClient.favoritesdebug`
- 版本：`2.9.7-repair.21`（`versionCode 20261230`）

注意：`deliverables/` 被 `.gitignore` 忽略。该目录里可能还保留早期构建的原包名 APK；发布时只上传并排安装版，避免发布两个 APK。

## 二、安装、兼容性与数据保留

### 安装包信息

- 最低系统：Android 4.0（API 14）
- 编译目标：API 26
- 并排安装版包名：`com.RobinNotBad.BiliClient.favoritesdebug`
- 原包名：`com.RobinNotBad.BiliClient`

项目为保证旧手表、词典笔兼容，使用较旧的 Android Gradle Plugin 和目标 SDK，不应随意提高 `minSdk` 或更换为需要较新系统的框架。

### 正确的更新方式

用户设备上安装的是并排包名版。更新时只能对同一个包名执行覆盖安装：

```powershell
adb install -r "deliverables\BiliTerminal-download-cache-side-by-side-debug.apk"
```

注意事项：

- 不要卸载旧版，否则登录态、缓存数据库、分类关系、播放进度会丢失。
- 不要安装原包名版；其包名不同，会与并排版同时存在，桌面出现两个应用。
- 覆盖安装必须使用相同的 debug 签名证书；签名不一致时 `adb install -r` 会失败。
- 安装后可检查是否只有一个目标包：

```powershell
adb shell pm list packages | findstr RobinNotBad.BiliClient
```

本轮已在连接的 XS_watch（Android 8.1 / API 27，物理分辨率 368×448）上使用 `adb install -r` 验证 `repair.21`，确认缓存分类与视频长按在震动后自动完成并回弹，无需等待手指抬起；第二次长按在按住期间即可自动打开分类设置页或删除缓存视频，普通短按进入分类仍正常。后续重新连接设备后先执行 `adb devices`。

## 三、构建环境与命令

### 环境要求

- JDK 17
- Gradle 7.4（优先使用仓库自带 Wrapper）
- Android SDK Platform 33
- Android SDK Build-Tools 30.0.3 或与 Android Gradle Plugin 7.3.1 兼容的版本

### 只构建并排安装版

```powershell
.\gradlew.bat assembleDebug -PseparateInstall=true
```

输出：

```text
app\build\outputs\apk\debug\app-debug.apk
```

`-PseparateInstall=true` 会给 applicationId 增加 `.favoritesdebug` 后缀。发布时只需复制这一个产物并命名为：

```text
BiliTerminal-download-cache-side-by-side-debug.apk
```

### 本机 Windows 注意事项

旧版 Android Gradle Plugin 在中文项目路径下可能误报路径问题。可将项目同步到纯英文临时目录后构建；临时工程中还需要覆盖 `buildToolsVersion '30.0.3'`。此前使用过的本机环境包括：

- SDK：`C:\Users\Administrator\AppData\Local\Temp\bili-android-sdk-current-a`
- Android 用户配置：`C:\Users\Administrator\AppData\Local\Temp\bili-android-user-home-a`
- Gradle 离线缓存：`build\gradle-home-ready`

这些临时目录可能被清理，继续维护前应以实际环境为准。

## 四、本轮维护的重点修改

以下修改从 `v2.9.7-repair.1` 延续到 `v2.9.7-repair.21`。

### 1. 收藏夹和下载修复

- 收藏夹目录改用 `x/v3/fav/folder/created/list`，按 `has_more` 读取全部页，并保留旧接口回退。
- 正确映射 `fid`、完整 `id`、标题、封面和视频数量，修复收藏夹目录打不开的问题。
- 保留原本可用的收藏视频列表接口与收藏/取消收藏操作。
- 下载使用 HTTP Range 断点续传，任务状态、字节数和失败原因持久化。
- 下载地址过期或续传失效时重新获取地址并继续；下载完成前校验文件长度和续传起点。
- “我的缓存”恢复下载任务入口，可以查看下载队列、实时进度和可恢复状态。

### 2. 缓存虚拟分类与拖拽管理

- 分类是 SQLite 中的虚拟归属关系，不移动、不复制真实媒体文件。
- 删除分类只删除分类关系，视频回到“未分类”；删除单个缓存才删除文件、记录和归属。
- 主页面包含“+ 创建分类”、分类列表和未分类视频；分类页通过“+ 添加视频”选择未分类视频。
- 支持父分类、子分类和分类内部页面；分类详情将子分类和视频混合在同一个列表中排序。
- 分类与视频顺序持久化到 `cache_category.db`，数据库版本为 v5。
- 父分类封面按当前混排顺序递归取第一个有效视频，排序变化后动态更新。
- 拖动分类到另一个分类中央会放大并高亮目标文件夹，松手直接成为其子分类。
- 修复分类页面返回误触全局主菜单的问题。
- 修复多 P 缓存顶部分集删除时的列表索引崩溃，删除后使用完整新快照更新列表。
- 分类和视频普通单击仍分别进入分类和播放视频；不存在额外的“短按进入分类”手势。
- 长按约 320ms 震动后，继续移动即进入拖拽排序；震动后原地松手只记录一次长按，不打开管理界面。
- 4 秒内连续长按两次同一项：分类打开设置页面（不再直接删除或弹出菜单）；视频直接删除并继续显示底部提示“缓存视频已删除”。
- 分类设置页面复用原项目在线收藏夹编辑页面的同款布局，移除“简介”标题和输入框；保存和删除只在本地 `CacheCategoryStore` 中操作，不调用 `FavoriteApi`。

### 3. 本地播放进度

- 新增 `local_playback.db` 的 `playback_progress` 表，按缓存目录和分集保存位置、时长、完成状态及可用 `aid/cid`。
- 内置播放器启动时读取进度；播放中只在内存累计，每 10 秒合并写入一次进度与离线事件，暂停、拖动、完成和退出时立即提交。
- 距结尾不足 5 秒或 5% 时标记完成，下次从头播放。
- 缓存页和分集页显示“已看 xx%”或“已看完”。
- 删除整个缓存或单个分集时清理对应进度；删除分类不影响进度和视频文件。

### 4. 新建缓存元数据与离线观看补报

- 下载完成后在缓存目录原子写入 `metadata.json`，保存 `aid`、`cid`、标题、分集标题和下载类型。
- 元数据不保存 Cookie、UID、登录令牌或完整播放地址。
- 内置播放器在无网时记录观看会话、实际观看时长、开始位置和结束状态，按账号 `mid` 隔离。
- 联网且账号一致时依次补报历史、有效观看确认和播放心跳；成功后删除待上报事件，只保留本地进度。
- 每次播放使用独立 UUID，离线重复观看同一视频会形成多条独立记录。
- 观看完成的历史进度使用 `progress=-1` 上报，避免片尾被记为第 0 秒。
- “偏好设置”提供“离线观看记录并补报”开关，默认开启。
- “设置”中提供“补全旧缓存信息”，通过标题、分P和时长匹配唯一候选并原子补写 `metadata.json`，不移动原视频文件。
- 历史缓存没有 `aid/cid` 时仍可保存本地进度，但无法可靠补报在线历史。

### 5. 启动流程、更新提示与个人主页修复

- 关闭官方自动更新提示，并隐藏设置中的“检查更新”入口。
- 启动页不再做阻塞式 HTTP 可达性探测；仅按本地网络状态分流，联网进推荐页并保留失败回退缓存页，无网直接进缓存页。
- Cookie 刷新移至后台，不再阻塞启动。
- 修复个人主页将 B 站 HTTP 412 验证网页当作 JSON 解析的问题。
- 个人主页用户信息优先使用名片接口并保留旧接口回退；动态、投稿和专栏支持刷新 WBI 密钥及公开接口回退。
- 个人主页只加载当前页签，降低并发请求触发风控的概率。

### 6. 卡顿治理与安全优化

- 缓存页使用单线程刷新器、单任务合并和文件/元数据版本号；冷启动扫描一次，播放器或设置页返回时版本未变不再全量扫描文件。
- 从播放器返回只按 `cacheKey` 查询对应视频进度并局部更新条目；下拉刷新仍可强制发现外部新增文件。
- 文件扫描、分类归并、排序和封面摘要都在专用后台线程；分类、排序、删除、下载完成、删除分集等入口统一使缓存版本失效。
- `CacheCategoryStore` 改为进程内单例，分类归属、视频排序和播放进度批量读取；只有封面实际变化时才写数据库。
- 播放进度与离线事件改为独立串行写队列，同一视频最新待写状态合并；删除操作与新写入按序列屏障排序，避免旧写入回插。
- 离线补报改为延迟启动、单线程分批上传，失败按 30 秒、2 分钟、5 分钟、15 分钟退避，账号切换或网络恢复后优先重试。
- 分类/视频列表的建行和 `DiffUtil` 移到后台，仅把结果提交到界面；进度变化只刷新对应条目，Glide 按显示尺寸缩小解码。
- 拖拽目标使用手指下实际子视图，移动命中约每 80 毫秒更新一次；嵌套目标通过分类位置索引更新，单击和长按监听器复用。
- 动态更新、消息、Cookie 与应用信息检查延后并错开在首屏稳定后执行；启动网络监听不再阻塞进入主界面。
- 视频详情、用户主页、搜索和登录页只保留相邻 ViewPager 页面；本地库异常时降级处理，数据库升级保留已有数据。

### 7. 崩溃修复与后台播放

- 修复缓存页退出后 RecyclerView 预取仍用已销毁 Activity 上下文加载封面，触发 `You cannot start a load for a destroyed activity` 的问题；封面加载改用 Application 上下文。
- 内置播放器新增“后台播放”按钮，在线视频和缓存视频都可切换到仅音频的前台服务播放，画面隐藏并回到原浏览页面。
- 后台播放支持通知栏暂停、继续、停止，并注册系统媒体会话，可在手表媒体卡片或耳机按键控制；点击通知或媒体卡片会先停止服务并按当前进度回到播放器，避免双声道重叠。
- 本地缓存后台播放继续沿用 10 秒合并保存进度和离线观看补报；在线播放结束后异步上报历史进度。
- 服务在 Android 4.0 使用普通 `startService()`，Android 8.0+ 使用 `startForegroundService()`；通知渠道、媒体会话和悬浮窗类型均带版本保护。
- 修复开启后台播放时退出 Activity 在主线程同步释放 IjkPlayer 导致卡死、系统出现 `Activity destroy timeout` 的问题；Activity 与服务的原生播放器释放均移到后台线程。
- Android 6.0+ 首次后台播放引导开启“显示在其他应用上层”权限；拒绝权限时回退为通知栏/媒体卡片控制。

## 五、关键代码位置

| 路径 | 作用 |
| --- | --- |
| `app/src/main/java/com/RobinNotBad/BiliClient/activity/video/local/LocalListActivity.java` | “我的缓存”主页、分类详情、分类和视频管理操作 |
| `app/src/main/java/com/RobinNotBad/BiliClient/adapter/video/LocalVideoAdapter.java` | 缓存混合列表、稳定 ID、拖拽和长按手势 |
| `app/src/main/java/com/RobinNotBad/BiliClient/helper/sql/CacheCategoryStore.java` | 虚拟分类、父子关系、视频归属和排序读写 |
| `app/src/main/java/com/RobinNotBad/BiliClient/helper/sql/CacheCategorySqlHelper.java` | `cache_category.db` 表结构与 v5 迁移 |
| `app/src/main/java/com/RobinNotBad/BiliClient/helper/sql/LocalPlaybackStore.java` | 播放进度、元数据和离线待上报事件读写 |
| `app/src/main/java/com/RobinNotBad/BiliClient/helper/sql/LocalPlaybackSqlHelper.java` | `local_playback.db` 表结构与迁移 |
| `app/src/main/java/com/RobinNotBad/BiliClient/util/OfflinePlaybackReporter.java` | 联网监听、事件合并、补报和退避重试 |
| `app/src/main/java/com/RobinNotBad/BiliClient/api/FavoriteApi.java` | 收藏夹目录、收藏视频和收藏夹管理请求 |
| `app/src/main/java/com/RobinNotBad/BiliClient/service/DownloadService.java` | 可恢复下载服务 |
| `app/src/main/java/com/RobinNotBad/BiliClient/util/NetWorkUtil.java` | 网络请求和 HTML 验证页识别 |
| `app/src/main/java/com/RobinNotBad/BiliClient/api/UserInfoApi.java` | 个人主页数据请求、WBI 回退和验证页容错 |
| `app/src/main/java/com/RobinNotBad/BiliClient/activity/user/favorite/FavoriteFolderEditActivity.java` | 原项目在线收藏夹编辑页面，缓存分类设置页面的样式参考 |
| `app/src/main/java/com/RobinNotBad/BiliClient/activity/video/local/LocalCacheCategoryEditActivity.java` | 缓存分类设置页面（复用官方收藏夹编辑页面样式，保存/删除仅操作本地分类） |
| `app/src/main/res/layout/activity_local_cache_category_edit.xml` | 缓存分类设置页面布局（不含简介输入项） |
| `app/src/main/java/com/RobinNotBad/BiliClient/activity/player/PlayerActivity.java` | 内置播放器、后台播放交接与恢复入口 |
| `app/src/main/java/com/RobinNotBad/BiliClient/service/BackgroundAudioService.java` | 后台仅音频播放服务、通知控制和媒体会话 |

## 六、本地持久化数据

- `cache_category.db`：`cache_category` 保存分类名称、封面、父分类和顺序；`cache_video_category` 保存视频归属和顺序。
- `local_playback.db`：`playback_progress` 保存本地播放位置；`playback_event` 保存尚未成功上传的观看会话。
- 应用缓存目录中的 `metadata.json`：保存单条缓存的公开视频元数据。

这些数据库和缓存文件只存在于用户设备。仓库不能提交数据库、Cookie、`local.properties`、签名文件、缓存文件或个人账号信息。

## 七、当前交互实现与待验证事项

当前实现（`v2.9.7-repair.21`）：

- 分类文件夹：普通单击进入分类；长按约 320ms 震动，震动后约 80ms 自动完成本次长按并回弹，不再等待手指抬起，继续按住不会重复计数；4 秒内再次长按同一分类打开 `LocalCacheCategoryEditActivity` 设置页面。震动后直接移动，或自动回弹后继续明确拖动，仍可进入拖拽排序。
- 缓存视频：普通单击播放；长按约 320ms 震动，震动后约 80ms 自动完成本次长按并回弹，不再等待手指抬起，继续按住不会重复计数；4 秒内再次长按同一视频直接删除缓存目录、分类归属和本地播放进度，并底部提示“缓存视频已删除”。震动后仍可拖动排序，拖动会清除待确认的长按状态，避免误删。
- 分类设置页面复用官方在线收藏夹设置页面样式，仅去掉“简介”输入项；页面内保存和删除只操作本地 `CacheCategoryStore`，不访问在线收藏夹接口；删除保留官方页面的二次点击确认。
- 拖动开始、加载数据、进入分类、打开设置页面或页面 `onPause()` 时会清除待确认的“第二次长按”状态，避免误删。
- 不存在额外的“短按进入分类”手势；分类只通过普通单击进入。
- 内置播放器控制栏展开菜单中提供“后台播放”按钮；点击后退出播放器画面、继续播放声音，并通过一个可拖动的 36dp 圆形悬浮按钮随时回到视频主界面；也可通过通知栏、手表媒体卡片或媒体按键暂停/继续/停止。
- 后台音频正在播放时，在前台打开另一个视频：原后台任务不销毁，只暂停播放并保留悬浮返回窗，通知显示“前台看视频时已暂停”；前台观看期间通知栏/媒体按键的“继续”不会恢复后台声音，避免双路重叠。关闭前台视频后，原后台视频从暂停位置自动继续；若后台原本是用户手动暂停，则仍保持暂停。
- 从悬浮窗或通知切回原后台视频时，先正常关闭当前前台播放器，再停止后台服务并接管进度进入原后台视频。
- 修复前后台切换/退出播放器时的 ANR 卡死：根因是弹幕更新线程在播放器暂停或回跳后执行超长的 `SystemClock.sleep(60 - d)`，而 `PlayerActivity.onDestroy()` 在主线程调用 `DanmakuView.release()` 并无限 `Thread.join()`；现已将负等待改为最长 100ms 分段检查退出标记，join 设置等待上限，弹幕释放与分P/清晰度/听视频/互动切换时旧 IjkPlayer 的 stop/release 均移出主线程。

本轮验证结果：

1. 已执行干净构建 `clean assembleDebug -PseparateInstall=true --offline`，产物无增量打包空洞；并已用 `adb install -r` 覆盖安装到连接的 XS_watch（Android 8.1 / API 27，368×448），版本确认为 `2.9.7-repair.21`（`versionCode 20261230`），`minSdk` 仍为 14。
2. 分类自动回弹实测：对分类“如听仙乐耳暂明”先做一次 600ms 长按，随后启动 4000ms 的持续按住 `input swipe`；在进程仍运行（`still_down=True`、手指未抬起）时查询界面，`mResumedActivity` 已自动切换为 `LocalCacheCategoryEditActivity` 设置页。零位移与 1px 微移两种按住方式均通过，证明操作在震动后自动触发，不依赖抬手或拖动。
3. 视频自动回弹实测：创建临时缓存 `zz_autocommit_test`（从系统 1.45MB 预置视频复制，不触碰用户原有缓存），先做一次 600ms 长按，再做 4000ms 第二次按住；在手指仍按住时（`still_down=True`，约 1.8s）检查，临时缓存目录已经被删除；抬手后未重复触发，测试目录确认已清理。
4. 防重复与短按回归：第一次长按只记录一次，因此第二次长按能继续命中同一项并触发设置页/删除；自动回弹后再抬手不会重复计数或触发单击；普通短按分类仍能正常进入分类页。
5. 全程 `logcat` 无 `FATAL EXCEPTION`、`ANR in com.RobinNotBad` 或 `Input dispatching timed out`；`repair.20` 的后台播放暂停/恢复与防卡死修复保留在同一构建中。
6. Android 4.0 真机仍需在条件允许时补做实机回归；后续保持“先同步到纯英文临时目录再干净构建”的流程。

## 八、已知限制

- B 站接口来自社区逆向，服务端更新后仍可能再次失效。
- 离线观看补报属于尽力上报，B 站可能因时间、风控或年度统计规则忽略部分旧事件，不保证年度总结完整显示。
- 仅内置播放器记录缓存播放进度和离线会话，第三方播放器不纳入。
- 历史缓存缺少 `aid/cid` 时不能可靠补报在线数据。
- Debug APK 使用调试签名，不适合直接提交应用商店。

## 九、发布前检查清单

1. 执行 `git status`、`git diff --check`，确认没有个人数据、数据库、APK 或密钥进入提交。
2. 只构建 `-PseparateInstall=true` 版本，核对包名为 `com.RobinNotBad.BiliClient.favoritesdebug`。
3. 使用 `adb install -r` 覆盖安装，并确认设备上只有一个 BiliClient 目标包。
4. 验证收藏夹、下载任务、缓存分类、播放进度、离线补报、旧缓存信息补全和个人主页。
5. 在获得发布授权后推送 GitHub，并创建 Release；附件只上传一个并排安装版 APK。
6. 记录版本号、提交哈希、APK 大小和 SHA-256。

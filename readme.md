# 哔哩终端 · BiliClient 维修增强版

一个面向 Android 手表、词典笔和小屏设备维护的第三方 B 站客户端。

> **重要说明**
>
> 本项目是非官方维护分支，与哔哩哔哩、上游原作者及任何第三方客户端都没有隶属关系。
> 本项目不包含账号 Cookie、登录令牌、用户缓存数据库或发布签名文件。所有登录信息和缓存数据均只保存在用户设备上。

- GitHub：<https://github.com/sbsbsbdj/biliclient>
- 上游仓库：[RobinNotBad/BiliClient](https://gitee.com/RobinNotBad/BiliClient)
- 许可证：GNU General Public License v3.0
- 最低系统：Android 4.0（API 14）
- 当前基线：上游 `develop` 分支，提交 `f2b1aca5b179b57b426503773722f75637b6c785`

## 项目来源与声明

本仓库基于 **RobinNotBad/BiliClient（哔哩终端）** 的 `develop` 分支继续维护。
应用名称、原有界面设计和大部分基础功能均来自上游项目；本仓库保留上游提交历史，并按照 GPL-3.0 继续发布。

上游项目曾参考或使用以下开源项目的代码、布局和社区整理的 B 站 API：

- [WearBili](https://github.com/SpaceXC/WearBili)
- [腕上哔哩](https://github.com/luern0313/WristBilibili)
- [bilibili-API-collect](https://github.com/SocialSisterYi/bilibili-API-collect)

由于哔哩哔哩接口由社区逆向整理，部分接口可能随服务端更新随时变化。本分支会针对已经确认失效或明显影响使用的部分进行修复。

## 本分支重点维修与优化

### 1. 收藏夹接口修复

- 收藏夹目录改用 `x/v3/fav/folder/created/list` 分页接口。
- 完整读取多页收藏夹，并正确映射 `fid`、完整 `id`、标题、封面和视频数量。
- 保留分页接口失败时回退到 `list-all` 的能力。
- 回退模式下按需获取缺失的收藏夹封面。
- 修复收藏夹名称、数量和后续收藏/取消收藏操作之间的兼容问题。
- 保留原有视频列表接口，避免影响已经正常的收藏视频操作。

### 2. 下载可靠性重构

- 下载内容使用 HTTP `Range` 从本地已有字节继续传输。
- 下载状态、已下载字节、总大小、当前阶段和错误原因持久化到 SQLite。
- 网络中断、应用切后台或下载服务被系统结束后，保留半成品和恢复位置。
- 重新进入下载页面时会识别中断任务，并显示“可继续”状态。
- 下载地址过期、返回 403/404 或续传位置失效时，自动重新获取播放地址并继续。
- 校验服务器返回的 `Content-Range` 起点，避免错误追加造成文件损坏。
- 下载完成后同步文件、校验长度并移除临时标记，然后才显示为已完成缓存。
- 下载进度在界面和通知中持续更新，失败时显示可理解的具体原因。
- 视频下载统一使用新的可恢复下载服务，避免旧下载器删除半成品。

### 3. “我的缓存”虚拟分类

- 分类是视频与分类关系，不使用伪装成文件夹的物理目录。
- 分类操作不会移动、复制或改写视频文件。
- 主页面直接展示“+ 创建分类”、分类列表和未分类视频。
- 分类卡片沿用收藏夹页面的封面、标题和视频数量样式。
- 删除分类只清除分类关系，视频自动回到“未分类”。
- 分类页提供“+ 添加视频”，从可滚动的未分类缓存列表中选择视频。
- 历史缓存没有分类记录时自动归入“未分类”。
- 分类名称、分类封面和视频归属关系均持久化到 SQLite。

### 4. 小屏交互优化

- 分类页左上角返回按钮只退出当前分类，不再误触全局菜单。
- 未分类视频连续长按两次直接删除，无需确认弹窗。
- 已分类视频连续长按两次直接移出当前分类，媒体文件保持不变。
- “我的缓存”主页提供“下载任务”入口，可直接查看下载队列与实时进度。
- 添加视频使用独立可滚动列表，分类数量较多时不需要在长菜单中查找。
- 分类创建、重命名、删除和视频选择均使用适合小屏的紧凑控件。

### 5. Android 兼容性

- 继续支持 Android 4.0 及以上设备。
- 保留 `armeabi-v7a`、`x86` 和原项目已有的 ABI 配置。
- 提供原包名 APK 和可并排安装的调试 APK，便于处理旧安装包的签名冲突。
- 不提高 `minSdk`，不更改原有设备方向与圆屏适配机制。

### 6. 更新提示管理

- 关闭启动时对上游官方版本服务的自动检查。
- 隐藏设置页中的官方“检查更新”入口。
- 保留免责声明、公告和夜间提醒等非更新功能。

## 主要功能

- 推荐、热门、排行榜、入站必刷、时间线
- 视频详情、评论、相关推荐、收藏、投币、点赞和三连
- 动态、消息、关注列表与 UP 主信息
- 收藏夹目录和收藏视频
- 普通视频、分页视频和仅音频缓存
- 可恢复下载任务与明确的下载状态
- 本地缓存播放和虚拟分类管理
- 内置播放器、弹幕、字幕和画质选择
- 搜索、历史、稍后再看、直播和番剧相关功能

## 安装

从本仓库的 **Releases** 页面下载 APK。

### 推荐：并排安装版

文件名：

```text
BiliTerminal-download-cache-side-by-side-debug.apk
```

包名：

```text
com.RobinNotBad.BiliClient.favoritesdebug
```

该版本可以与旧版哔哩终端同时安装，但需要重新登录。

### 原包名版

文件名：

```text
BiliTerminal-download-cache-original-debug.apk
```

包名与原项目一致：

```text
com.RobinNotBad.BiliClient
```

如果设备上的旧应用使用不同签名，Android 会拒绝覆盖安装。此时请使用并排安装版，或在备份必要数据后卸载旧版。

所有 APK 均为 debug 签名，不适合用于正式商店发布，也不包含发布签名密钥。

## 从源码构建

### 环境要求

- JDK 17
- Android SDK Platform 33
- Android SDK Build-Tools 33.0.2
- Gradle 7.4（仓库自带 Wrapper）

### 构建原包名 debug APK

```bash
./gradlew assembleDebug
```

输出：

```text
app/build/outputs/apk/debug/app-debug.apk
```

### 构建可并排安装的 debug APK

```bash
./gradlew assembleDebug -PseparateInstall=true
```

该构建会使用 `.favoritesdebug` 包名后缀。后缀为兼容此前测试包而保留，不表示功能只包含收藏夹修复。

### Windows 中文路径

旧版 Android Gradle Plugin 在部分 Windows 中文路径下会误报路径问题。可将项目复制到纯英文临时路径构建，或在本地临时设置：

```properties
android.overridePathCheck=true
```

该设置不需要提交到仓库。

## 数据与隐私

- 本仓库不包含任何用户的 B 站 Cookie、`SESSDATA`、`bili_jct`、Token、账号 UID 或缓存数据库。
- 登录状态和缓存数据由应用在用户设备本地保存。
- `.gitignore` 排除了 `local.properties`、APK、签名文件、数据库、环境变量文件和本地构建目录。
- 发布 APK 中不嵌入维护者的账号信息或签名密钥。
- 请勿在 Issue、Pull Request 或截图中上传 Cookie、二维码登录信息、手机号或其他个人数据。

## 已知限制

- 本分支不是哔哩哔哩官方客户端。
- B 站接口变更可能导致部分功能再次失效。
- Debug APK 使用 Android 默认调试证书，不适合作为正式签名版本分发。
- 项目没有在每一种手表、词典笔和 Android 4 设备上完成实机回归。
- 私密收藏夹、下载增删和登录态相关功能需要有效账号才能完整验收。

## 开发与提交

```bash
git clone https://github.com/sbsbsbdj/biliclient.git
cd biliclient
git checkout main
./gradlew assembleDebug
```

提交前至少执行：

```bash
git diff --check
./gradlew assembleDebug
```

## 许可证

本项目代码遵循 **GNU General Public License v3.0**，详见 [LICENSE](LICENSE)。

上游项目说明中的界面布局和部分素材另遵循其原有授权。转载、修改和再发布时请保留来源说明、许可证和对应版权信息。

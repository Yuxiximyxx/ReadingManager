# 阅读管理器 ReadingManager

聚合各阅读软件的书架与阅读进度，点开直达对应章节。

手机上的阅读软件越来越多，每家的书又不相同：这个管理器把各家的
书架和「读到哪一章」汇总到一处，在管理器里点开一本书，就跳回对应
软件、直接落在那一章继续读。

## 形态

一个 APK 两副身份：

- **管理器 App**：MIUIX 界面，汇总展示书架（按最近阅读倒序）、
  来源接入状态、诊断日志；
- **LSPosed 模块**（传统 Xposed API）：驻在各阅读软件进程内抓
  书架/进度、执行打开指令。管理器与模块之间走公共下载目录的
  文件通道（`Download/ReadingManager/`），不依赖 Provider 直连。

打开一本书的统一机制：模块在宿主进程内把目标进度写进宿主自己的
进度存储，再走宿主自己的打开通路拉起阅读页。进度以宿主侧为单向
真相源，管理器只汇总与下发打开指令，不篡改进度。

## 接入状态

| 来源 | 状态 |
|---|---|
| 独立版阅读（Legado，io.legado.app） | 已接入（v0.1.0）：读 `legado.db` 的 `books` 表，跳转 = 落进度 + 拉 ReadBookActivity |
| 起点读书 | 未接入（侦察已完成，见仓库外 recon） |
| QQ阅读 | 未接入（侦察已完成） |
| 番茄小说（谷歌版） | 未接入（侦察已完成） |

## 使用

1. 安装后在 LSPosed 里给模块勾选作用域「阅读」，强停一次阅读；
2. 打开管理器，按提示授予「全部文件访问」（通道读写需要）；
3. 在阅读里读几页书，回到管理器即可看到书架与进度；
4. 点任意一本书，跳回阅读并落在记录的章节。

## 构建

GitHub Actions 出正式签名包（workflow_dispatch 手动触发）。
本地构建把 keystore 放到 `app/signing/readingmanager.jks`
（或用环境变量 `RM_KEYSTORE_FILE` 等注入），缺失时回退 debug 签名。

包名 `io.github.yuxiximyxx.readingmanager`，minSdk 34。

Copyright © 2026 Yuxiximyxx

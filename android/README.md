# 小豆邀请码 · 安卓 App

将「小豆邀请码公开网络聚合器」做成原生安卓 App，手机上直接运行，不需要电脑端 Python 服务。

- 应用名：小豆邀请码
- 包名：`com.xiaodou.invitewatch`
- 最低系统：Android 7.0（API 24）
- 目标系统：Android 14（API 34）

## 功能

- 启动后自动抓取 10 个公开来源；
- 自动去重、按来源 / 状态 / 新鲜度评分；
- 支持「优先推荐」「1 小时内」「全部记录」筛选；
- 点任意一条可查看详情，并支持复制邀请码、打开官方邀请页、打开来源页；
- 支持手动刷新和自动监控（App 打开期间每 60 秒刷新一次，切到后台暂停）；
- 结果缓存在本机，下次打开先显示上次结果，再后台刷新；
- 单个来源失败不影响其他来源，状态栏会显示失败数量并可查看详情。

## 权限与边界

- 只申请 `INTERNET` 和 `ACCESS_NETWORK_STATE` 权限；
- 只读取公开可访问的网页 / 公开 JSON，不登录 App、不逆向 App 私有接口、不绕过验证码；
- 不自动提交、不自动兑换、不批量尝试邀请码；
- 明文 HTTP 只对 `bbs.abm365.cn` 放行，其余强制 HTTPS；
- 自动监控只在 App 打开且处于前台时运行，没有后台常驻服务；
- 邀请码先到先得，最终以 App 内显示为准。

## 构建

要求：

- JDK 17
- Android SDK Platform 35
- Android SDK Build-Tools 35.0.0

```bash
cd android
JAVA_HOME=/path/to/jdk17 \
ANDROID_HOME=/path/to/android-sdk \
KS_PASS='你自己的签名密码' \
./build.sh
```

`build.sh` 会在缺少 `keystore/xiaodou-release.jks` 时自动生成自签名 keystore；该目录已加入 `.gitignore`，不要提交私钥。构建产物为 `xiaodou_invite_watch_v1.0.0.apk`。

## 源码结构

```
android/
├── AndroidManifest.xml
├── build.sh
├── res/                         # 颜色、圆角卡片、按钮、矢量图标
└── src/com/xiaodou/invitewatch/
    ├── MainActivity.java        # 界面、列表、自动刷新、详情弹窗
    └── Sources.java             # 公开来源抓取、解析、去重、评分（纯 Java）
```

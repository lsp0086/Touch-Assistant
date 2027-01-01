# Touch Assistant（重写版）

这是对照 `Touch Assistant 2.38` 反编译结果重写的一套实现：**Kotlin + 自绘 View + 三个 overlay 窗口（球 / 面板 / 整屏遮罩）**，只保留核心功能，去掉了原版的 Firebase / 内购 / PairIP / 三层窗口 / 13 态 int 状态机。

- 反编译分析见上一级目录：`TouchAssistant-2.38-实现逻辑拆解.md`
- 包名 `com.local.touchassistant`，minSdk 31（Android 12）、targetSdk 35
- 构建：`./build.command`（一键 release：清理 → 编译 → 导出 `dist/` → 再清理），或 Android Studio 直接 Run
- 仓库范围：只提交源码 / 文档 / `screenshots/` / `keystore/`；`.gradle/`、`.kotlin/`、`build/`、`dist/`（APK + md5）都被 `.gitignore` 排除，构建产物只在本地

---

## 1. 目录结构

```
app/src/main/java/com/local/touchassistant/
├─ FloatingService.kt          // AccessibilityService：托住悬浮层 + 订阅配置
├─ KeepAliveService.kt         // 常驻守护：前台通知 + 20s 自检 + Shizuku 自愈
├─ core/
│   ├─ Config.kt               // 不可变配置（替代原版 40+ 个 static 字段），含 JSON 序列化
│   ├─ ConfigStore.kt          // SharedPreferences + StateFlow
│   └─ ShizukuBridge.kt        // Shizuku shell 通道（可选）：系统开关直连 + 无障碍自愈
├─ overlay/
│   ├─ ScreenGeometry.kt       // WindowMetrics 取真实屏幕与安全区（替代原版 10×10 探针窗）
│   ├─ Phase.kt                // 显式阶段机
│   ├─ BallGlyph.kt            // 球面图标（三点 / 橙子 / 小羊 / 猫爪 / 月亮 / 小星星）
│   ├─ FloatingView.kt         // 唯一绘制/手势层：球 ↔ 九宫格
│   └─ OverlayHost.kt          // 三个 overlay 窗口（球/遮罩/面板）的尺寸/位置/吸附、隐藏/唤出
├─ action/
│   ├─ ActionId.kt             // 动作表（31 项，含 3 个需要 Shizuku 的进阶动作）
│   ├─ Actions.kt              // 动作执行 + 权限降级
│   ├─ ScreenShotter.kt        // takeScreenshot → 相册 → 直接分享出去
│   └─ Glyphs.kt               // 内置矢量图标（无位图资源）
└─ ui/
    ├─ SettingsActivity.kt     // 代码拼装的设置页（无 XML / 无 ViewPager）
    ├─ Pickers.kt              // 动作选择、应用选择、取色盘
    └─ Ui.kt                   // 尺寸/圆角等小工具
```

---

## 2. 与原版的关键差异

| 维度 | 原版 2.38 | 本实现 |
| --- | --- | --- |
| 窗口 | 3 个 `TYPE_ACCESSIBILITY_OVERLAY`：探针 10×10 + 球大小触摸窗 + 全屏画布 | 球窗（恒球径，永不改尺寸）+ 面板窗（按需 add/remove，恒面板尺寸）；面板开着时再加一层整屏透明遮罩 |
| 坐标 | `getRawX()` 直接当窗口坐标，靠探针窗算出 `t0/u0` 补偿 | `WindowMetrics` + 首帧 `getLocationOnScreen` 一次性标定 `originDelta` |
| 展开时触摸 | 全屏画布切成可触摸 → **整屏被吃掉** | 整屏透明遮罩吃掉一切：点面板外只收面板、**不穿透到下层应用**（不再"关面板顺手点了下面的按钮"） |
| 状态 | `CanvasFrame.D0` 13 个 int 值 + 4 个 animator 字段 | `sealed interface Phase` + 单个 `ValueAnimator`，`resetToCollapsed()` 任何时刻可归零 |
| 手势 | `GestureDetector`（收起态小窗）+ 自绘三击计数（画布）两套 | 一套 `onTouchEvent`，只有这里派发 |
| 动画打断 | 500ms 内连点把时长设 0，偷偷瞬移 | 按剩余距离算时长，`cancel` 后重新设目标 |
| 动作 | `ze.a()` 里 33 个 if 分支，权限检查散落 | `Actions.run()` 单入口 + `ActionId.requirementNote` 声明前置条件，缺权限统一跳系统页 |
| 截图 | 先把悬浮层隐藏 2 秒再 `performGlobalAction(9)` | `takeScreenshot()`（需 `canTakeScreenshot`），落相册后直接拉起分享，界面不出现；失败才退回全局动作 |
| 亮度还原 | 只记在内存 `App.b0`，进程死就丢 | 落 SharedPreferences |
| 设置页 | 4 页 ViewPager + 1400 行自写 `SmoothViewPager` | 单页滚动 + 代码拼装行组件 |
| 球外观 | 只能调圆角/形状，球面固定三点 | **永恒正圆**，6 套球面图标（橙子 / 小羊 / 猫爪 / 月亮 / 星星 / 三点），全部 Path 现画 |
| 系统截图 | 无法规避，长截图里带球 | 可选 `FLAG_SECURE`（系统截图/长截图/录屏拍不到），并支持全屏/名单应用自动隐藏 |
| 依赖 | Firebase Analytics/Crashlytics、Play Billing、PairIP、Material | core-ktx / appcompat / material / coroutines / **Shizuku api+provider（可选能力）** |
| 常驻与守护 | 只靠前台服务，被系统关掉后要用户自己重新点开 | 前台常驻通知 + 20s 自检，**能用 Shizuku 自动把无障碍写回** |
| 系统开关 | Wi-Fi / 数据 / 飞行模式只能开系统面板 | 有 Shizuku 时直接 `svc wifi|data`、`cmd connectivity airplane-mode` 真开关 |
| 打包 | 无（Play 渠道） | `./build.command`：清理 → release 编译（自动生成/复用签名）→ 导出 `dist/` + md5 → 再清理 |

---

## 3. 关键实现说明

### 3.1 单窗口怎么做到"球和面板共用一个窗口"

- `Phase` 决定窗口形状：`Collapsed / Dragging / Snapping` → 球大小；`Opening / Open / Closing` → 面板大小。
- `OverlayHost.applyLayout()` 是唯一的窗口写入口：算出目标屏幕矩形 → 写入 `params.width/height/x/y` → 把同一份几何传给 `FloatingView.updateGeometry()`。
- 展开前先 `applyLayout(forceWide = true)` 再启动动画，避免首帧被窗口裁掉。
- 收起时 `Closing` 仍算"宽窗口"，动画结束后才真正缩回球大小。

### 3.2 点击外部收起（1.11 起是整屏透明遮罩）

面板一展开就先 add 一层 **整屏透明遮罩窗**（不画任何东西、`TYPE_ACCESSIBILITY_OVERLAY`、**触摸模态**，
不带 `NOT_TOUCH_MODAL` / `NOT_TOUCHABLE`），再 add 面板窗 —— add 顺序决定层级，遮罩在球窗上面、面板窗下面。

- 面板内的触摸照旧命中格子或空白（面板在遮罩之上）；
- 面板外任何位置按下 → 落在遮罩上 → 立刻收面板；遮罩留到这条手势的 `UP` 才摘，
  **整条手势都留在遮罩里**，下面的应用一帧都收不到；
- 1.11 之前靠面板窗的 `FLAG_WATCH_OUTSIDE_TOUCH` + `ACTION_OUTSIDE` 收面板，问题是那一下触摸
  **同时落到了下层 App**：看着像"关面板顺手点了下屏幕"，在游戏里还会被当成误点，两次点得近一点
  就变成误双击（"点击/双击识别错"的真正来源）。
- 遮罩不挂 `FLAG_SECURE`：它整屏透明，挂上只会在截图/录屏里留一整块直角打码块。

### 3.3 阶段机

```kotlin
sealed interface Phase {
    data object Collapsed : Phase
    data object Dragging : Phase
    data object Snapping : Phase
    data class Opening(val kind: PanelKind) : Phase
    data class Open(val kind: PanelKind) : Phase
    data class Closing(val kind: PanelKind) : Phase
}
```

`FloatingView.open()/close()` 只做"从当前 progress 动画到 0 或 1"，动画结束才落到稳定态。旋转、改配置、服务销毁一律 `resetToCollapsed()`，不会停在半开。

### 3.4 动作表（原版 33 项 → 新版 30 项，逐项对照）

原版 2.38 的动作表在 `ze.O`（标题 `R.string.action_title_*`）与 `ze.P`（图标 `ic_action_*`），执行入口是
`ze.a(int actionId)`。**编号必须分清两个很像的动作**：

- **#2 `action_title_home`「主页」**：`ze.a()` 里是 `c(2)` → `performGlobalAction(GLOBAL_ACTION_HOME)`，**真的回系统桌面**。
- **#19 `action_title_main`「应用主页」**：`if (i == D) e(new Intent(this, MainActivity.class))` → **回到本应用自己的页面**，
  不是桌面。这一条之前只在代码里做了（`OPEN_APP`），文案叫「打开本应用」、差异表里也没有列出来，容易被当成漏做，现已按原版改为「应用主页」。

| # | 原版 | 实现要点 | 新版 |
|---|------|----------|------|
| 0 | 无 | `return` | `NONE` |
| 1 | 展开面板 | `j(0)` 展开 | `OPEN_MENU` |
| 2 | 主页 | `GLOBAL_ACTION_HOME` 回桌面 | `HOME` |
| 3 | 返回 | `GLOBAL_ACTION_BACK` | `BACK` |
| 4 | 最近任务 | `GLOBAL_ACTION_RECENTS` | `RECENTS` |
| 5 | 上一个应用 | 连按两次 RECENTS（间隔 = 双 tap 超时 ×0.8） | `PREVIOUS_APP`（同款两连击） |
| 6 | 分屏 | `GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN`（API 28+） | `SPLIT_SCREEN`（API 31+，低版本提示） |
| 7 | 截图 | 原生取图（`GLOBAL_ACTION_TAKE_SCREENSHOT`）+ 2s 后恢复控件 | `SCREENSHOT`（走 `takeScreenshot`，球本身不进截图） |
| 8 | 电源菜单 | `GLOBAL_ACTION_POWER_DIALOG` | `POWER_MENU` |
| 9 | 通知面板 | `GLOBAL_ACTION_NOTIFICATIONS` | `NOTIFICATIONS` |
| 10 | 快捷设置 | `GLOBAL_ACTION_QUICK_SETTINGS` | `QUICK_SETTINGS` |
| 11 | 切换输入法 | `InputMethodManager.showInputMethodPicker` | `KEYBOARD_SWITCH` |
| 12 | 同步开关 | `ContentResolver.setMasterSyncAutomatically` | `SYNC_TOGGLE` |
| 13 | 锁屏 | `GLOBAL_ACTION_LOCK_SCREEN`（API 28+） | `LOCK_SCREEN` |
| 14 | 位置 | 打开定位设置页 | `LOCATION` |
| 15 | Wi-Fi | API 29+ 只能进面板，低版本直接开关 | `WIFI` |
| 16 | 飞行模式 | 打开设置页 | `AIRPLANE` |
| 17 | 蓝牙 | Android 12+ 只能进面板，否则直接开关 | `BLUETOOTH` |
| 18 | 自动旋转 | 写 `accelerometer_rotation`（要 WRITE_SETTINGS） | `AUTO_ROTATE` |
| **19** | **应用主页** | **`startActivity(Intent(this, MainActivity.class))` —— 回到本应用自己的页面** | **`OPEN_APP`「应用主页」** |
| 20 | 手电筒 | `CameraManager.setTorchMode` | `FLASHLIGHT` |
| 21 | 移动数据 | 打开数据设置页（Shizuku 就绪时直接切） | `MOBILE_DATA` |
| 22 | 音量面板 | `ADJUST_SAME + FLAG_SHOW_UI` 弹系统音量条 | `VOLUME_PANEL` |
| 23 | 响铃/振动/静音 | 轮换 `ringerMode`（要勿扰访问权限） | `RING_MODE` |
| 24 | 最高亮度 | 写 `screen_brightness = 255`，记住原值 | `BRIGHTNESS`（合并 24+25 一个开关） |
| 25 | 还原亮度 | 写回记住的原值 | 同上 |
| 26 | 启动快捷方式 | 选一个 shortcut 启动 | 删除（收藏面板覆盖） |
| 27 | 启动应用 | 选一个 Activity 启动 | 删除（收藏面板覆盖） |
| 28 | 收藏应用（面板） | 面板里的 9 个收藏格 | `FAVORITES_PANEL`（合并 28+29） |
| 29 | 收藏应用（按钮） | 长按球直接开的收藏 | 同上 |
| 30 | 音量 + | `adjustStreamVolume` | `VOLUME_UP` |
| 31 | 音量 - | 同上 | `VOLUME_DOWN` |
| 32 | 静音切换 | 同上 | `MUTE` |
| — | （原版没有） | — | `NIGHT_MODE` / `CLEAN_BG` / `FORCE_STOP` 三项是新增，走 Shizuku |

需要前置权限的动作在 `ActionId.requirementNote` 里声明，`Actions` 里统一降级为打开对应系统设置页 + Toast。

### 3.5 截图

```kotlin
service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, callback)
```

成功 → `Bitmap` → MediaStore（`Pictures/Screenshots`）→ 按配置 `ACTION_SEND` 拉起系统分享面板。本应用不弹任何预览界面；分享面板被后台限制拦住时，Toast 告知"已保存到相册"。

---

### 3.6 球面图标

`BallGlyph` 是纯 Path 绘制，不用一张图片资源：

- `RINGS` 同心圆（**默认**，一圈一圈往里收，最里是实心圆点；由外到内三道环，线宽与透明度同步递减，接近 iOS 那种"雷达/靶心"观感）、
  `DOTS` 三点、`ORANGE` 橙子（高光 + 分瓣线 + 叶子）、`LAMB` 小羊（绒边 + 脸 + 耳朵 + 腮红）、
  `PAW` 猫爪、`MOON` 月亮（两圆 `Path.Op` 差集成月牙）、`STAR` 小星星，共 7 套；
- 每套图标自带底色，收起态整颗球就是一枚小徽章；展开时底色向面板底色渐变（`lerpColor`），
  所以不会出现"橙色球突然变黑面板"的跳变；
- **形状固定为正圆**：原版的"圆角方形 / 圆角可调"整条链路删掉了，`cornerDp` / `BallShape` 不再存在。
- 所有图形都收在球内（最外 0.78r），外面的圆边不会把图案切掉：`橙子` 改成整颗切面（八瓣 + 高光弧 + 两片内收的叶子），
  `小羊` 的绒毛圈收到 0.545r、耳朵压到脸下面，`小星星` 收到 0.56r —— 之前这三个的叶子/耳朵会顶到球边被裁成直角。
- 半隐（3.10）时球面图标会一起淡到 45% 并保持半透明，避免屏幕上出现"被切成一半的靶心"，
  同时又不至于变成一颗空白小圆片。
- 应用图标也换成了同一套视觉：`mipmap-anydpi-v26/ic_launcher`（自适应图标，108dp 视口，深色对角渐变底 + 三道白环 + 橙色圆心），
  带 `monochrome` 单色层，Android 13 的主题图标也能用；`roundIcon` 共用同一份。

### 3.7 截图与"长截图会不会拍进去"

| 场景 | 行为 |
| --- | --- |
| 本应用截图动作用 | `takeScreenshot()` → 窗口 alpha=0 隐身 → 落相册 → 直接拉起分享，界面不出现预览 |
| 拿不到 `takeScreenshot` | **默认不再退回系统截图**（`screenshotFallbackToSystem=false`），只 Toast 告知；避免"自己截图走了系统截图" |
| 系统截图 / 长截图 / 录屏 | 打开「系统截图时隐身」后给悬浮层打 `FLAG_SECURE`，系统这一侧拍不到它；代价是部分 ROM 会连截屏本身一起失败（AOSP 33 实测 `screencap` 直接报错），所以默认关闭 |
| 本应用截图 + 已开 `FLAG_SECURE` | 截图前临时摘掉 secure 标记，截完恢复，保证自己的截图不会变成黑块 |

### 3.8 自动隐藏（全屏游戏防误触）与唤出

- **触发**：`hideInApps` 名单里的应用在前台，或「全屏时自动隐藏」开启且 `AccessibilityWindowInfo` 里没有任何 `TYPE_SYSTEM`（状态栏/导航栏都消失，即沉浸式全屏）→ 把 overlay 窗口**整个摘掉**，不是透明化。
- **去抖**：窗口事件 350ms 去抖 + 1.4s 后补一次复检（系统栏显隐是渐进的，避免停在错误状态）；服务刚连上时也主动判一次。
- **唤出**（三条独立通道）：
  1. 屏幕左右两侧各一根 9dp 宽、180dp 高的透明感应条，覆盖球原来的纵向范围，**向内滑 ≥26dp** 唤出；
  2. **双击音量上键**（`canRequestFilterKeyEvents` + `FLAG_REQUEST_FILTER_KEY_EVENTS`），按键本身照常生效、不消费；
  3. 有通知权限时留一条常驻通知，点一下唤出（`PendingIntent` → 广播 → 服务）。
- **手动唤出优先**：手动唤出后本次前台应用不变期间不再自动隐藏（`manualOverride`），换应用后规则重新生效。
- 注：手势导航下，从屏幕边缘向内滑会被系统返回手势先截走，第 1 条只在三键导航或系统未启用返回手势的区域有效，所以默认推荐第 2 条。

### 3.9 多出来的两个无障碍能力，用在哪

```xml
android:canRetrieveWindowContent="true"      <!-- 只为判断"状态栏在不在"（getWindows 的类型），不读界面文本 -->
android:canRequestFilterKeyEvents="true"     <!-- 只为识别音量键双击，按键照旧透传 -->
```

代码里对窗口信息只取 `window.type`，对前台应用只取 `event.packageName`，没有抓取任何界面内容或文本。

### 3.10 闲置后贴边只留一半

- 收起态静止 `halfHideDelayMs`（默认 2400ms，可在设置里 800~8000ms 调）后，**如果球已经贴在左右边缘**，
  就把球向外滑出 0.5 个球径，屏幕上只留半颗；不在边缘（比如手动拖到中间）就不动，避免球凭空漂移。
- 实现上是**窗口不动、只改绘制位移**：`FloatingView` 多一个 `drawOffsetX`，`onDraw` 里
  `canvas.translate(-originX + drawOffsetX, -originY)`；窗口包围盒仍在原处，超出屏幕的部分被窗口裁剪，
  正好形成"半圆贴在边上"的效果，且不会因为窗口移出屏幕而丢触摸。
- **叫醒**：半隐时按下 → `onBallTouchDown()` → 190ms 弹回整颗，**这一下同时算一次正常点击**（不用点两下），
  点完给 6s 宽限期再进入闲置，避免刚展开/刚收起就立刻缩回去。
- 复位时机：拖动开始、展开面板、唤出、配置变化都会 `resetHalfHide()`；`persistPosition()` 只存逻辑位置，
  半隐偏移不写进 `ballX`，所以改分辨率/重启后位置不会跑偏。
- **闲置半透明和贴边半隐是两件独立的事，可以同时生效**：闲置时整颗球（球身 + 描边 + 球面图标）一起降到
  `IDLE_ALPHA = 170/255`，看上去就是一颗真正半透明的球；贴边后仍然是半透明的半圆。
  （中途试过"半隐时把球身强行补回不透明求好看"，结果就是用户看到的"半透明根本没生效"，已回滚。）
- 半隐时球面图标只保留 45%（`glyphFade = 1 - halfFrac*0.55`）：既不会出现"半个靶心"的切口感，
  也不会变成一颗完全空白的小圆片、认不出是什么。
- 闲置判定从"一次性 `postDelayed`"改成了**500ms 自循环 ticker**（`idleAt` 时间点 + 收起态检查）：
  只要还没到点就一直等，到了就动作一次。之前是 `setPhase()` 里先 `restartIdleTimer()` 再 `phase = next`，
  计时器判断"是不是收起态"读到的是旧 phase，导致展开面板再点外面收起之后**闲置再也不触发**；
  一次性 postDelayed 还容易被任何一次 removeCallbacks 吃掉，属于"时好时坏"的根因，现在结构上排除了。
- 进边判定从"离边缘不超过 0.3 颗球"放宽成"**这半屏里离哪边近就往哪边藏**（不超过一颗球径就行）"：
  ROM 把窗口往里挤了几十像素时，旧门槛会导致永远不缩。
- 球体本身在窗口里**内缩 1.4dp 再画**（`pad`），衬边和 1.2dp 描边都完整落在窗口内。之前窗口尺寸就是球直径，
  衬边（2.5dp）和描边有一半画到窗口外，被裁成四方四正的直角，看起来像"球的边被切了"。

### 3.11 位置不用只靠拖

手势导航下，手指从屏幕边缘往里横拖会被系统返回手势先截走（`InputDispatcher: edge-swipe is stealing touch`
在 logcat 里能直接看到），球贴边时"横向拖走"因此不可靠。所以设置里加了「位置」卡片：

- 停靠边缘：靠左 / 靠右 一键切换；
- 垂直位置：5%~95% 滑杆。

`OverlayHost.refresh()` 现在每次配置变化都会 `restorePosition()` 按 `ballX/ballY` 重算球心，
所以这两个设置是即时生效的（改完不用重启服务）。

---

### 3.12 Shizuku 接入（可选）

不装 Shizuku 一切照旧；装了并授权后多出三块能力，全部经 `core/ShizukuBridge.kt` 统一走 shell（uid 2000）：

| 能力 | 命令 | 没有 Shizuku 时 |
| --- | --- | --- |
| Wi-Fi / 移动数据 / 飞行模式 真开关 | `svc wifi`、`svc data`、`cmd connectivity airplane-mode` | 退回打开系统面板 |
| 夜间模式 | `cmd uimode night yes|no` | Toast 提示需要 Shizuku |
| 清理后台 / 强停当前应用 | `am kill-all`、`am force-stop <pkg>` | Toast 提示需要 Shizuku |
| 无障碍自愈 | `settings put secure enabled_accessibility_services …` | 只能靠通知提示用户手动开 |

几点实现细节：

- **管理器包名是 `moe.shizuku.privileged.api`**，不是 `moe.shizuku.manager`（后者只是权限名字空间的一部分）。写错包名会导致「明明装了 Shizuku、也授权了，应用却一直显示未安装」。`<queries>` 里两个都声明了，代码里也留了别名兜底；
- 设置页有一行**诊断信息**（已安装/服务在跑/权限/版本/uid）。状态不对时先看这一行，一眼能看出卡在「没装 / 服务没启动 / 没授权」哪一层；
- `Shizuku.newProcess` 在 13.x 被收成 private，这里用**反射**取方法；取不到就把「shell 通道不可用」，所有功能自动降级，不会崩；
- 命令统一丢到单线程 `shizuku-shell` 上跑，带 2.5s 超时 + `destroy()`，不阻塞主线程；
- 开关类动作把「读状态 → 切状态 → 回显 on/off」写成一段 `sh` 脚本一次执行完，避免两次 IPC 之间的竞态；
- 设置页「Shizuku」卡片四种状态：未安装 / 未运行 / 未授权 / 已就绪，点一下就按状态跳对应动作（官网下载页 / 拉起 Shizuku / 申请授权）；
- 注册了 `addBinderReceivedListenerSticky` + `addBinderDeadListener`，Shizuku 服务起来或挂掉时卡片会**自己刷新**，不用杀进程重进；
- 授权弹窗调不起来时（部分 ROM 拦后台启动 Activity）回退成直接拉起 Shizuku，让用户手动授权。

### 3.13 常驻守护（GKD 那种做法）

- `KeepAliveService` 是 `specialUse` 前台服务，`START_STICKY` + `stopWithTask=false`，通知常驻（`IMPORTANCE_MIN`，不响不亮），带「自检 / 暂停」两个按钮；
- 每 **20s** 做一次自检：`AccessibilityManager` 里还有没有本服务 + 直读 `Settings.Secure` 兜底（部分 ROM 缓存不准）；
- 掉了就分两条路：Shizuku 可用 → 直接 shell 写回 `enabled_accessibility_services` 并 `accessibility_enabled=1`，2.5s 后复查；不可用 → 通知文案切成「悬浮球已掉线，点这里去重新开启」；
- 进程被系统重启后 `onStartCommand` 第一件事也是自检 + 自愈，所以「被杀 → 拉起来 → 自己把无障碍补回去」是闭环的；
- 设置页还有「忽略电池优化」入口（`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`），省电策略是掉线的主要原因。

---

### 3.14 开机自启与后台隐身（照 GKD 的做法）

三件事：

1. **开机自启**：`BootReceiver` 接 `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` / `QUICKBOOT_POWERON`，收到就
   `startForegroundService(KeepAliveService)`；如果 `autoRecoverAccessibility` 开着且 Shizuku 就绪，同时把
   无障碍写回 `settings put secure enabled_accessibility_services`。无障碍本身没有任何 API 能自己打开，
   所以「自启」等于「把守护拉起来 + 能自愈就自愈，不能就发通知」。
2. **最近任务隐身**：`SettingsActivity` 和 launcher alias 都加了 `excludeFromRecents="true"` + `taskAffinity=""`，
   切到后台在最近任务里是干净的，不会露出截图卡片。
3. **桌面图标隐身**：桌面入口做成 `activity-alias`（`.ui.Launcher`），设置页开关通过
   `setComponentEnabledSetting(DISABLED)` 把它关掉 —— 应用从桌面/抽屉里消失，进程、悬浮球、常驻通知照旧。
   恢复入口是**点常驻通知**（通知的点按就是打开设置页），所以不会把自己锁死。

设置页新增「启动与隐藏」卡片：开机自启（默认开）、隐藏桌面图标（默认关，带恢复提示）、以及一行说明。

开关是**自己画的**（`ui/ToggleSwitch.kt`）：之前用 `SwitchCompat`，默认样式下轨道被拦腰截断、圆点比轨道还大还跑到轨道外面，
```
  ●   ▬▬▬   （旧：圆点在轨道左外侧）
 ▬▬▬●        （新：圆点永远在轨道里）
```
现在轨道 44×26dp、圆点 20dp、160ms 缓动，也不会因为系统主题不同变形。

### 3.15 首帧定位：先隐藏、量准了再淡入

- 悬浮窗口刚加进去时，个别 ROM 会再调整一次窗口坐标。直接画出来就会看到球"从屏幕中上区域飞过来再落位"。
  现在 `attach()` 里先把 `view.alpha = 0`，`calibrateOnce()` 确认位置后再 120ms 淡入；900ms 兜底必显形，不会把球弄丢。
- 校准改成**有界 + 收敛复核**：只接受 ≤48dp 的偏差（真实设备上唯一的偏差来源就是状态栏/导航栏），
  补完再量一次，超过 3 轮或偏差不像系统栏就归零重来。
  早期版本一次性把测得的大偏差（up to 200dp）写进 `originDelta` 且永不复查，窗口被顶到屏幕外，
  就是"球偏在一边 / 像是从别处飞过来"的根源。

### 3.16 固定签名（换设备、换构建类型都不变）

- `debug` 和 `release` **共用 `keystore/release.jks` 同一把 key**。以前只有 release 用这把钥匙，debug 走机器自己的
  `~/.android/debug.keystore`，于是"换台机器 / 先装 debug 再装 release"就 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。
- `build.command` 每次构建都读证书指纹，和 `keystore/FINGERPRINT.txt` 比对，不一致直接报错退出（防止拿错 keystore 悄悄换签名）。
- `app/build.gradle.kts` 在没有 keystore 时**直接失败**，不再偷偷退回机器私有 debug key。
- `./build.command --install` 改成先 `install -r` 覆盖，失败才卸载重装（卸载会清设置）。
- 当前固定指纹（SHA-256）：`80:60:94:B1:59:65:CB:E5:20:C8:FA:52:83:08:89:CE:D5:FC:9A:74:0A:B3:A6:89:B7:F7:92:E9:05:D1:41:5B`


### 3.17 开机自启为什么一直不生效（1.3 才真正修好）

三个原因叠在一起，缺一条就"完全没反应"：

1. **`android:exported="false"`**。`BOOT_COMPLETED` 是系统广播，很多 ROM（含部分 AOSP 定制）不会往
   `exported=false` 的接收器投递，等于广播从来没进来过。改成 `exported=true` + `priority=1000`。
2. **前台服务启动异常把后面全带走了**。旧版 `BootReceiver` 直接 `KeepAliveService.start()`（specialUse 前台服务），
   Android 14 起后台启动会抛 `ForegroundServiceStartNotAllowedException`，异常一出，
   后面的"Shizuku 写回无障碍"根本不会执行。现在每一步单独兜住（`BootHelper.runBootFlow`）。
3. **无障碍状态判断字符串比较错**。系统里存的是缩写 `com.local.touchassistant/.FloatingService`，
   旧代码拿全名去 `equals`，永远 false，于是明明开着也报"未开启"、也从不自愈。现在按 `pkg/` 前缀 + `.FloatingService` 后缀判断。

还要说清楚边界：**无障碍服务没有任何 API 能让应用自己打开**。悬浮球长在无障碍服务里，所以"开机后球在不在"取决于
①系统记着无障碍是开的（系统自己会重绑，不需要我们做）②国产 ROM 的「自启动 / 后台弹出」白名单放行了本应用。
代码能做的只有：把广播真正收下、把守护拉起来、能用 Shizuku 就把设置写回、把状态查清楚告诉用户卡在哪一步。

设置页「开机自启」卡片因此有三样东西：开关、**自启动检查**（机型/系统/开机时长/无障碍是否在跑/电池优化是否豁免/上次跑完的结果）、
**去系统里放行自启动**（MIUI / ColorOS / vivo / 华为 / 荣耀 / 三星 / 魅族 的自启动页，找不到就退到应用信息页）。

### 3.18 面板收起时"球从屏幕中间飞过去"

两个独立原因，1.3 都处理了：

1. **动画本身就横穿了一段**。面板矩形是"以球为中心、再被屏幕边界挤回来"算的，球贴边时两个中心差 ~76dp
   （实测：球心 x=1014，面板窗口 530..1080，中心 805）。旧代码尺寸和位移都用线性的 `t`，
   展开时看得出来，收起时就是"一颗小球从屏幕中间滑回边上"。
   现在尺寸 / 位置 / 圆角统一用 `p = t²`：**四条边单调收进**，前段快速缩（体量还大，看不出位移），
   后段已经缩到球大小，就贴着球的位置收进去。
2. **窗口换尺寸的那一两帧**。收起结束时窗口要从面板矩形缩回球矩形，surface 会被重建一帧，
   这期间 View 的绘制原点已经是"球左上角"、窗口还是"面板矩形"，球就被画到画布左上角 —— 也就是屏幕中间。
   1.3 先用 70ms 淡出 → 换窗 → 110ms 淡入遮这一段；1.5 换成"先把窗口原地挪到球的位置（尺寸不变），下一帧再缩尺寸"
   （见 3.20），绘制原点与窗口不再错位，球不会横穿屏幕。

### 3.19 收起时的"黑块"与"按钮最后才出现"（1.5）

**先说清那个黑方块是什么。** 用户录屏里收起时有一块**直角**黑方块从面板左上角滑到球的落点、尺寸还会变 ——
那块**不是绘制的画面**，是 `FLAG_SECURE`（设置里「系统截图时隐身」打开）在**录屏/截图时的打码块**。
证据：把同一份代码的 `secureFromCapture` 打开再录屏，`dumpsys` 里窗口 `fl=` 多一个 `SECURE`，
录屏立刻复现出同样的直角黑块，并且它的 bounds 会随窗口尺寸变化逐帧放大（`screenshots/23-secure-mask.png`）。
所以：

- 屏幕上本来就看不见它（`FLAG_SECURE` 只影响捕获），只在"你录屏回看"时才出现；
- 关掉「系统截图时隐身」录屏就不会有黑块，但代价是球会进截图/长截图 —— 这两件事本来就互斥；
- 1.5 仍把真正的"窗口尺寸变化"那一两帧压掉了（见下），因为它在**不开**隐身时也会露一两个深色帧。

**"面板做果冻收起，按钮最后收好了再显示"** 按这个顺序重做了（`screenshots/22-collapse-jelly.png`）：

1. 收起动画期间面板本身做一次轻微**果冻抖动**：`1 + 0.04·sin(3.6πt)·t(1-t)·4`，两端严格归零，不会切边；
2. 球面图标（一圈一圈那个）改成**只在最后 22% 出现**（`glyphIn = (0.22 - t)/0.22`，再平方），
   也就是面板一路收成深色圆、落到位之后图标才亮起来，不再是"面板还大着就带着图标在缩"；
3. 尺寸收缩拆成两步：**先只挪位置（尺寸不变，内容按屏幕坐标画 → 画面一动不动）**，
   下一帧再缩尺寸；缩尺寸时**换窗**（`removeView` → `addView`）而不是 `updateViewLayout`，
   因为窗口变小后系统会把上一帧的大 buffer 拉伸着显示，那个拉伸帧就是深色块；
4. 新窗口先以窗口级 `alpha=0` 加进去，画完第一帧再用 130ms 淡到 1（`lp.alpha` 的 `ValueAnimator`，
   不是 `View.alpha` —— View 的 alpha 遮不住 surface 本身）。

实测（模拟器 API 33，60fps 录屏逐帧量球区亮度）：改之前收起尾部有 5 个捕获帧的深色块，
现在只剩 **1 个捕获帧（≈16ms）的空档**，之后是球的淡入；不再有整块的黑，也没有横穿。

**1.6 又把「图标什么时候出现」收紧了一步**（原版就是这个顺序，之前理解偏了）：

- 面板一弹出来，球面图标立刻消失（面板上本来就不该有小球图标）；
- **整个收起动画期间一个图标都不画**：面板一路缩成纯色圆、落到球的位置，
  这时候屏幕上是一颗没有图案的球；
- 只有窗口换好、球真正落定之后，图标才和球一起淡入 —— 所以不会再出现
  "图标先在窗口左上角冒出来、再滑到球心"那种错位（那是换窗那一帧绘制原点还是旧窗口造成的）。

`screenshots/26-collapse-v16.png` 是逐帧证据：面板 → 收成球（无图标）→ 换窗 1 帧 → 球 + 图标出现。

### 3.20 「隐藏后台任务」不是「隐藏桌面图标」

用户原来的诉求是"最近任务列表里不出现"，而旧版把它实现成了关掉桌面入口（`activity-alias` DISABLED），
通知被关掉时就等于把自己锁死。1.3 拆开：

- **后台任务隐身**：`excludeFromRecents` + `taskAffinity=""`，manifest 级，永远生效，不需要开关。
- **隐藏桌面图标**（危险，默认关）：改成确认弹窗，写清两条找回路径（常驻通知 / 系统设置→应用→Touch Assistant），
  并且**顺手把常驻通知拉起来**，保证藏起来后还有一个能点回来的入口。
- **一次性迁移**：旧版把开关打开过的配置，升级后第一次加载（绑上无障碍或打开设置页都算）会自动把
  `hideLauncherIcon` 置回 false，并真的 `setComponentEnabledSetting(ENABLED)` 把桌面图标放回来 —— 已实测。
- 设置页另加一行「进不去的时候从这里回来」→ 直接跳本应用的系统「应用信息」页。

### 3.21 1.6：图标画风、可调不透明度、设置页反馈、截图不留球

**① 球面图标重画成「羊了个羊」那种卡通萌系。**
原来那套（三点 / 猫爪 / 月亮 / 星星）是几块纯几何图形，太素。1.6 统一改成：圆胖轮廓、
奶油白/糖果色、眼睛带高光、统一腮红、小闪光，全部收在 0.8r 内不会被球边裁掉，
图标在 48dp 的球上也照样认得出（`screenshots/24-glyphs.png`）。

底色也一起降低了饱和度：**橙子原来是 0xF0821E（橘得很重）**，现在是奶油底 `0xFFF3E2`，
橙子本身画成一颗带表情的果子；小羊薄荷绿、猫爪樱粉、月亮夜空蓝、星星葡萄紫、三点糖果珠。

**② 闲置不透明度改成可调。** 原来写死 170/255，用户改不了。现在配置里是 `idleAlpha`，
设置页「外观」多了一条「闲置不透明度 30–255」的滑杆，球身、描边、图标一起跟着淡。

**③ 设置页所有选项改完立刻刷新 + toast。**
原来点完一个动作只写进配置，行上的文字要等下次进页面才更新，看着就像"没生效、也没提示"。
现在统一走 `applyPick()`：写配置 → 刷新整页数值 → 弹一句 toast（如「第 3 格已设为「收藏应用面板」」）。
每行右侧还加了一个「›」，一眼能看出这行点开是要选东西的。

**④ 截图 / 长截图不再留球，也不再留黑块（新方案）。**
先给结论：**没有公开 API 能让一个 overlay 窗口"从截图里消失但屏幕上还在"**。
能查到的路只有三条：

| 做法 | 效果 | 代价 |
| --- | --- | --- |
| `FLAG_SECURE`（原有开关） | 球不进截图 | 很多 ROM 会在截图/长截图上留一块直角黑方块（1.5 的取证图就是它），AOSP 上甚至整次 `screencap` 直接失败 |
| `SurfaceControl.Transaction#setSkipScreenshot`（`SKIP_SCREENSHOT` 标志） | 真正"跳过这一层"，不留黑块 | 是 **@hide** 隐藏 API（AOSP `SurfaceControl.java` 里明确 `@hide`），要从应用侧拿到自己窗口的 `SurfaceControl` 还得靠反射 + 隐藏 API 绕过，各版本行为不保证；本机只有 API 33 镜像，没法验证，就没敢塞进去 |
| **检测到截图就把球撤掉几秒**（1.6 采用） | 截图本身照常成功、没有黑块 | 需要读相册权限；"正在拍的那一张"里可能还有球；但长截图是"先截一张 → 进编辑界面 → 再滚动拼接"，拼接时球已经撤掉，所以**长截图是干净的** |

所以 1.6 在「截图」卡片里加了「截图 / 长截图时自动藏球」+「藏球时长」（默认 6s）：
监听 `MediaStore` 里新出现的截图（只认 Screenshots 目录或名字带 screenshot 的，自己 `ta_*.png` 不算），
一出现就把球整个摘掉，到点再放回来；撤掉期间不弹通知、也不装边缘感应条。
实测：截图落盘后 1.2s 内窗口消失（`dumpsys` 里 `ty=2032` 从 1 变 0），6s 后自己回来。

想要"绝对不进截图"，仍然可以开「系统截图时隐身」，但要知道它的副作用就是那块黑方块。

### 3.22 1.7：位置与延迟生效、拖动不再弹面板

**位置滑杆、隐藏延迟改完不生效**，是三个独立缺陷叠在一起：

1. `applyConfig` 判"尺寸/图标变了"才重排窗口，`ballX/ballY` 变化只重绘不搬窗 —— 位置滑杆自然没反应。现在单独判 `positionChanged` → `OverlayHost.moveToConfigPosition()`，只重算球心，不重置拖动基准、不收面板、不抢吸附动画。
2. 隐藏延迟改完没有任何"重新计时"的动作，要等下一次闲置才生效。现在 `idleTimingChanged` → `rescheduleIdle()`，关开关就立刻取消半隐、改延迟就立刻重新计时。
3. 最隐蔽的一条：**拖动结束后 `phase` 一直停在 `Dragging`**，而变暗、贴边半隐、展开守卫都以 `phase is Collapsed` 为前提 —— 于是"只要拖过一次球，隐藏延迟怎么调都不生效"。现在统一收尾 `endDrag()`（清看门狗 → `Dragging=false` → 若面板开着先收起 → `Collapsed` → 持久化位置 → 重新计时），正在拖动、手势取消、点到窗口外、拖动画看门狗四条路径共用同一个收尾。

顺带把闲置计时的 6 秒宽限全部去掉，它会把用户设的 800ms 压成 6 秒，等于设置被忽略。

**拖动时面板自己弹出来、弹完不吸附**，真正的原因是**在触摸回调里同步改窗口坐标**：

- 日志实测：`ACTION_DOWN` 之后 30–60ms 收到 `ACTION_CANCEL`，取消时刻正好对齐"第一次真正改 `lp.x/lp.y`"。对照组：拖动期间完全不动窗口，整段 swipe 的 MOVE 全部正常送达、无 CANCEL。
- 修法：`OverlayHost.scheduleWindowUpdate()` 把 `updateViewLayout` 用 `post{}` 推到这一帧末尾执行，并合并多次变化、跳过无变化提交。改完后 1.5 秒慢拖全程无 CANCEL，球跟手并吸附到 `(948,382)`。
- 长按也参与其中：原来只"过了 slop 才取消长按"，慢拖前半秒会先触发长按（长按设为打开菜单时，就是"拖到一半面板自己弹出来"）。现在位移超过 `slop*0.5` 立刻取消长按。
- `expand()` 加守卫：`phase is Dragging` 时任何来源都不许弹面板；`ACTION_UP` 里拖动分支排在"面板已开"分支之前；拖动结束后 260ms 内的抬手不算点击。
- `ACTION_DOWN` 落在球外不再 `return false`（拦不住后续事件、还会让 MOVE 用上一次手势的陈旧基准造成瞬移），改为 `ignoreGesture` 标记 + 全部事件先判它。
- 半隐时"点一下先归位"原来是 190ms 动画，和拖动抢写窗口坐标，也是早期 CANCEL 的诱因；改成立刻归位。
- 窗口比球宽/高时，空白那半条会吃触摸；现在 `ACTION_DOWN` 按可见球心算半径，落在空白区直接忽略（这一步会让空白条吞掉那一击，不是真穿透，已接受）。

**取证命令**：`/tmp/dragtest.sh` 会从 `dumpsys window windows` 的 `mAttrs` 实时算球窗口中心，再 `input swipe` 1500ms，打印事件序列与结束位置。**注意半隐时可见球心 = 窗口中心 ± 66**，起点落在不可见半边会被 `ignoreGesture` 挡掉（表现为"点了没反应、MOVE 全被忽略"）。

### 3.23 1.8：图标和球一起出现、左右位置设置删掉

**图标慢半拍**：1.5 起为了遮住"换窗那一帧空档"，用的是窗口 alpha 0→1、130ms 淡入。问题在于球身是深色的、对着浅色壁纸，透明度刚涨到 0.2 就已经能看出是个黑球，而白色图标得等透明度到 0.7 左右才看得清 —— 主观上就是"按钮先出来、图标慢半拍"。现在 `resizeStep` 直接 `lp.alpha = 1f` 换窗，不做淡入：代价是新窗口第一帧是空的（约 16ms，肉眼基本无感），换来球和图标在第一帧就一起出现。`fadeWindowAlpha` 已无调用点，整段删掉。

**左右位置设置删掉**：松手已经是一律吸附到"离得近的那一边"（`ballCenter.x` 与可用区域中心比大小），再留一个「停靠边缘 靠左/靠右」就是第二套规则，和吸附互相打架。现在「位置」卡片只剩「垂直位置」一项 —— 水平方向只由拖动 + 就近吸附决定。

**验证**（API 33 模拟器）：点球开面板 → 点面板外收起，收起后截图采样球心那一行，`28` 的球身像素与 `108/132/179/162` 的图标笔画像素在同一帧里同时存在，且球窗口区域内没有整块近黑（无黑块）；开合循环、窗口 `550×550 ↔ 132×132` 正常。设置页「位置」卡片确认只剩「垂直位置 25 %」。

### 3.24 1.9：球原地不动，面板改成独立第二个窗口（彻底消掉闪）

**为什么以前一直闪**：1.4～1.8 都是「单窗口 + 一颗球长成面板」。展开要先把窗口从 132×132 放大到 550×550，收起又要缩回去；而缩尺寸在 Android 上不能 `updateViewLayout`（会把旧的大 buffer 拉伸一帧，出来一块纯黑），只能 `removeView` + `addView` 换窗，换窗那一帧新 surface 还没画，于是：
  - 展开：窗口先变大 → 面板画出来 → 球图标消失，中间那颗球在窗口里被重新定位一次，看着像"按钮闪一下"；
  - 收起：面板缩成球 → 换窗 → 修尺寸 → 修透明度，四步各占一两帧，怎么调都会有一两帧不对劲。

**现在的结构（1.9）**：

| | 窗口 | 尺寸 | 什么时候在 |
|---|---|---|---|
| 球 | 一直存在 | 恒为球径，**永不改变** | 收起态可见；面板展开时 `INVISIBLE` + `FLAG_NOT_TOUCHABLE` |
| 面板 | 展开时才 add | 恒为面板尺寸，**永不改变** | 展开态 |

- 展开：球**原地不动**，只把自己的可见性关掉（不摘窗口、不改尺寸，所以不会闪），面板在它旁边另开一个窗口出现，入场只是自己 surface 内的绘制（1.13 起连 alpha/scale 都不动窗口，缩放和淡出全在 canvas 里，见 3.26）。
- 收起：1.9 是面板窗口直接摘掉、球立刻显形（"收起就显示"）；1.11 起改成 200ms 缩放+淡出，1.13 起这 200ms 缩放在 canvas 里朝球心缩（窗口不动），落定那一帧球和图标一起显形（见 3.26）。
- 因为两个窗口的尺寸都恒定，`firstStep` / `resizeStep` / 换窗 / 窗口 alpha 淡入这一整套全部删掉了。
- 面板的格子、空白区、点外面收起都走面板窗口自己的触摸；球窗口在展开期间 `NOT_TOUCHABLE`，不会把面板边缘的点击吃掉。1.11 起面板外那一下由整屏遮罩接手（见 3.2），不再穿透到下层应用。
- 球的拖动、吸附、闲置变暗、贴边半隐完全不变（这些只跟球窗口有关）；面板开着时球不参与闲置计时、也不许被挪位置（`moveToConfigPosition` 直接返回）。
- 截图临时隐藏：判据从"球的 phase"改成"面板窗口是否存在"，否则面板开着截图会把面板一起拍进去。

**1.9.1 补的两处（都是真机上会立刻踩到的）**：

- **位置更新的去重漏了 flags**：`scheduleWindowUpdate` 原来只比尺寸/坐标/alpha，收起后「去掉 `FLAG_NOT_TOUCHABLE`」这一次更新被当成"没变化"丢掉，结果球看得见但**点不动、拖不动**。现在 flags 也参与比对。
- **贴边球的拖动被系统边缘手势截胡**：半隐时露出的那半边完全落在系统的返回手势区里，从球上按下再横向拖，`InputDispatcher` 会打出 `Channel [Gesture Monitor] edge-swipe is stealing touch` 并把我们的手势 `ACTION_CANCEL` 掉。现在球窗口把自身矩形登记成 `systemGestureExclusionRects`（上限 200dp，一颗球远小于），在球上按下就不会被截胡。改完后同一条 `(1050,719)→(300,900)` 从右边缘拖动，吸附到左边缘 `(0,848)`，日志里 `stealing touch` 0 条。


**验证**（API 33 模拟器 1080×2340）：展开瞬间 `dumpsys` 里同时存在 `(0,1424) 550×550` 和 `(0,1633) 132×132` 两个 `ty=2032` 窗口，球的窗口坐标展开前后一模一样；收起后只剩球窗口、坐标仍是 `(0,1633)`；连点开合 5 轮后位置不变、进程存活；拖动 `(1050,719)→(300,900)` 吸附到左边缘 `(0,848)`；闲置 2.6s 后只露半边。过渡三帧截图里没有黑块、没有残留的球。


### 3.25 1.10：设置页横向分页、导入自己的图标、任意色值

设置项已经从 8 张卡长到 13 张，一屏根本放不下，"找一项要滑半天"就是这一版要解决的问题。

**横向分页（Tab）**：根布局改成 `标题区 + 一条可横滚的 Tab 条 + ScrollView`，Tab 条和标题固定在顶部不随内容滚。
`addCard(title, page)` 把"页标题 + 卡片"一起登记进 `pages` 表，切页就是把整组 `setVisibility`。
现在 9 页：权限 / 悬浮球 / 菜单 / 收藏 / 外观 / 截图 / 自动隐藏 / 高级 / 说明。
`showTab` 会把选中的药丸染成强调色、其余灰色，并把选中的那颗滚到 Tab 条中间——一屏放不下 9 个，不滚过去用户会以为只有前面几个。
**教训**：一开始 `refreshAll()` 只在原视图上刷文字，那些"条件行"（比如"移除自定义图标"只在导入过之后才出现）改完不现身；
改成 `applyPickRebuild()`（`store.update` → 整页重建 → Toast）。重建会丢当前页，所以 `buildTabs(prefer)` 要接着停回原来那一页——
第一版没做，改个球底色就被弹回"权限"页。

**导入 SVG / 图片图标**：`ACTION_OPEN_DOCUMENT` 选文件 → 读 `OpenableColumns.DISPLAY_NAME` 拿扩展名 →
`contentResolver.openInputStream` 拷进 `filesDir/glyph_custom.<ext>` → `CustomGlyph.load` 试着解码，成功才写配置。
拷进私有目录是关键：`content://` 的临时授权在重启后就失效，直接记 URI 会导致下次启动图标变空。
格式判定**不看扩展名**，读文件头 256 字节找 `<svg` / `<?xml`：很多图床给的 SVG 叫 `.png`，反过来也常见。
SVG 走 androidsvg `renderToPicture(320,320)` 再 `canvas.drawPicture`；位图按 inSampleSize 降到 ≥320 再见方铺 0.78r。
`CustomGlyph` 按 `path + mtime` 缓存 bitmap，拖球、开面板时不会反复解码。

**任意色值**：原来的颜色选择只有 12 个写死的色块，想指定某个品牌色就没路。
现在对话框 = 12 色盘 + 一个 `EditText`：`parseColor` 认 `#RRGGBB` / `#AARRGGBB`，顺带兼容省略 `#`、`0x`、3/4 位简写，边打字边更新左边预览圆。
输入框**留空 + hint 写当前值**：一开始预填当前色值再 `setSelection` 全选，结果输入法把新值和旧值拼成 `#FFFFF9F0A` 这种乱值，只能改成留空。
按"用这个色值"时若解析失败**不关对话框**，弹一句「色值格式不对，示例 #FF8800」让人就地改（默认 `setPositiveButton` 会先 dismiss，得覆盖它的 `OnClickListener`）。

**球底色可单改**：新增 `ballColor`（0 = 跟随图标自带底色）。外观页多了「球底色」行，改完会出现「球底色恢复跟随图标」——又一条条件行，所以这行的动作走 `applyPickRebuild`。

本轮验证（release 包 `v1.10-20261230-2203`，装到 1080×2340 模拟器）：

| 项目 | 结果 |
|---|---|
| 分页 | 首屏只显示「权限」页的 2 行；点「外观」→ 药丸换色、Tab 自动滚到中间、内容只剩外观+位置两张卡（`screenshots/30-settings-tabs.png`、`31-appearance-custom.png`） |
| 自定义图标 · SVG | 测试用一颗星星 SVG → 球变成白底星星（`ballColor=#FFFFFF` 同时验证底色覆盖） |
| 自定义图标 · PNG | 240×240 粉色笑脸 PNG → 球变成笑脸，底色回到 CUSTOM 的 `#2B2B30` |
| 图标选择器 | 8 格：7 个内置 + 「自定义」，自定义那格画的就是导入的图，当前选中项加蓝框（`screenshots/32-glyph-picker-custom.png`） |
| 色值输入 | 空框输入 `FF5533`（无 `#`）→ 预览圆立刻变红 → 应用后 `ballColor=0xFFFF5533`，配置与球体颜色都对（`screenshots/33-color-hex.png`） |
| 非法色值 | 输入 `FF5533#FF2B2B30` → 点确认弹「色值格式不对，示例 #FF8800」，对话框留在原地 |
| 条件行刷新 | 选完颜色停在「外观」页、立刻出现「球底色恢复跟随图标」，Toast 显示「球底色已改为 #FF9F0A」 |

### 3.26 1.11 → 1.13：整屏透明遮罩防误触 + 面板开合动画三次返工

用户提的两件事，其实是同一个根源：面板开着时，屏幕其余部分原来是"关面板 + 让下层应用也收到这一击"。

动画这块返工了三轮，结论一句话：**面板的窗口级 alpha/scale 一律不许动**。
1.11 用 `ViewPropertyAnimator` 做入场（alpha+scale）→ 用户："面板会闪一下再消失、又往最大放了一次"；
1.12 换成单一进度量 `panelProgress` 驱动窗口 alpha/scale → 用户："还是会闪，缩到一半又放大，
中间那帧还是默认白底黑图标"；
1.13 把动画**全部搬进 canvas**（窗口恒不透明、恒满尺寸），这才是稳的，见下面 ③。

**① 面板开着时铺一层整屏透明遮罩（`ScrimView`）**

- 新增第三个窗口：`TYPE_ACCESSIBILITY_OVERLAY`、尺寸 = 整个屏幕、`PixelFormat.TRANSLUCENT`、**不画任何东西**；
  flags 只有 `NOT_FOCUSABLE | LAYOUT_IN_SCREEN | LAYOUT_NO_LIMITS` —— **故意不带** `NOT_TOUCH_MODAL`/`NOT_TOUCHABLE`，
  它是触摸模态的，整屏的触摸全归它。
- add 顺序 = 球窗 → 遮罩 → 面板窗，层级天然是"球在下、遮罩中间、面板在上"，面板里的格子照常可点。
- 遮罩按下就 `collapse()`，但**遮罩留到这条手势的 UP 才摘**：先摘的话同一次按压的 UP 会被系统重新派发给
  下面的应用，又变回"误点一下"。
- 遮罩不挂 `FLAG_SECURE`：整屏透明窗口挂上只会在截图/录屏里留一整块直角打码块。
- 遮罩铺上后 **120ms（`SCRIM_GUARD_MS`）内的按下不算"点空白"**：这一下往往就是"把面板点出来的那一下"
  （部分 ROM 会把正在进行的那一笔补派给新加的整屏模态窗口），认了就是"面板一闪就消失"。吞掉而非放行，仍不漏到下层。

**② 入场保护 180ms（`FloatingView.INPUT_GUARD_MS`）**

面板刚弹出来的 180ms 内，落在面板上的按下不给高亮、抬手也不算点击。挡的是"连点两下开面板"的第二下 ——
它会正好落在面板中心格（收起），看起来就像"双击被识别成了收起"。实测连点两下球，面板稳定停在展开态。

**③ 弹出/收起动画（1.13：全部画进 canvas，窗口属性恒为 1）**

| | 1.10 | 1.11 ~ 1.12 | 1.13 |
|---|---|---|---|
| 弹出 | alpha 0→1 + scale 0.94→1，140ms | 窗口 scale 0.78→1 + alpha 0→1，140~280ms | **窗口不参与动画**：面板第一帧就是 100% 尺寸、不透明、用户配色，只有格子图标依次淡入（110~200ms） |
| 格子 | 九格一起亮 | 依次亮 + 每格再叠 0.86→1 小缩放 | 依次淡入，**不做每格的缩放**（那一层缩放会被读成"面板缩了一下又放大"） |
| 收起 | 面板窗直接摘掉，球瞬间显形 | 窗口 scale→0.86 / 0 + 淡出，200ms | 200ms：**在 canvas 里**朝球心缩到 0.42 + 淡出（`panelMorph` 1→0），播完才摘窗、球和图标同帧显形 |

- **为什么窗口级 alpha/scale 不能用**：底下的界面多半是白底黑图标（设置页就是），窗口只要有一帧处于
  "半透明 / 半尺寸"，透出来的就是那层白底黑图标 —— 用户看到的就是"闪一下，还不是当前效果、是默认的白底黑图标"。
  而且窗口属性的生效时机（首帧、换 layer 的那几帧）不完全由我们控制，这条路是堵死的。
- 现在 `addPanel` 里显式写 `alpha = 1f; scaleX = 1f; scaleY = 1f; setPanelMorph(1f)`，动画只碰
  `FloatingView.panelMorph`：`onDraw` 里 `saveLayerAlpha(255·m)` + `canvas.scale(s, s, 球心)` ——
  缩放锚点还是球心，但**每一帧都是我们自己画出来的深色面板**，中间不存在"别人画的帧"。
- 面板窗去掉 `FLAG_WATCH_OUTSIDE_TOUCH`（`panelFlags()` = `baseFlags()` 减这一位）：面板外的一切已由遮罩接管，
  面板自己再挂着这一位，部分 ROM 会在 `addView` 时补发一个 `ACTION_OUTSIDE`，把刚弹出来的面板立刻收掉。
- 遮罩铺上后 120ms 内的按下也不算"点空白"（`SCRIM_GUARD_MS`），同理。
- 收起时长 200ms 是有下限的：140ms 配后置曲线前段几乎不动、最后 70ms 塌完 ≈ 3~4 帧，肉眼就是"直接闪没"。
- 收起期间球保持 `INVISIBLE`（不是先显形再淡出）：球提前显形会跟面板叠一下，像两个东西同时在那儿。
- 收起动画进行中如果再展开，`dropClosingPanel()` 先把还没播完的那块面板掐掉，不会新旧两块叠着。
- `animMs = 0` 时格子直接到位、收起直接摘窗（`CLOSE_MS` 是不跟 `animMs` 走的常量）。

**验证**（API 33 模拟器 1080×2340，`v1.13-20261231-0947`）：

| 项目 | 结果 |
|---|---|
| 三个窗口同时存在 | 展开后 `dumpsys window windows` 里 3 个 `ty=2032`：面板 `(530,588) 550×549`、遮罩 `(0,0) 1080×2340`、球 `(948,797) 132×132` |
| 点面板外不穿透 | 面板开着时点「外观」Tab 的位置 → 面板收起、**设置页仍停在「权限」页**（1.10 及以前这一下会把 Tab 切走） |
| 点面板外只留一个窗口 | 收起后 `ty=2032` 数量回到 1（只剩球） |
| 格子点击有效 | 展开 1.2s 后点「返回」格 → 面板收起 + 真的返回上一屏（`topResumedActivity` 变成桌面） |
| 连点两下不误关 | `input tap` 连发两下球 → 面板仍在（3 个窗口），入场保护生效 |
| **入场帧（1.13）** | `animator_duration_scale=8` 放慢连拍：第一帧面板就是**满尺寸、不透明**的深色面板（没有小尺寸/半透明/白底中间帧），随后格子由中心向外淡入 |
| **收起帧（1.13）** | 同法连拍：满尺寸深色面板 → 半尺寸仍为深色（半透明）→ 更小更淡 → 摘窗、球显形，全程没有浅色/白底帧 |

### 3.27 1.14→1.16：单击第一下先"浮出按钮"（不弹面板）+ 四向滑动 + 开合曲线换成开源那套

**① 单击第一下只让按钮浮出来，面板留给第二下**

回落两次才定稿，两版都被用户点名否掉，记下来免得再走：

- ~~1.14：另开第四个 overlay 窗口，在球的屏幕内侧弹一个 44dp 小按钮~~ —— 否："不是这个额外弹出一个按钮的要求"。
- ~~1.15：球本身"化形成按钮"（球身淡出、按钮顶上来）~~ —— 否："不是让你变成一个按钮，而是按钮浮出来"。

1.16 的做法（`FloatingView.buttonMorph` / `drawButtonFace`，**仍是球那一个窗口，不再有第四个窗口**）：

- 第一下单击 → 按钮**浮在球面上**：球身原样不动当底座（只把球面图标淡掉让位），
  按钮略小于球（0.86r）、带投影 + 强调色细环 + `singleTap` 图标，缩放 0.62→1.0 + 淡入，
  时长/曲线跟面板弹出**共用同一套**（`openMs()` + `openInterpolator()`），所以"按钮浮出 → 面板弹出"是一套动作。
- 语义上这一下点击被**按钮消费**：`OverlayHost.onBallTap()` 在 `Config.tapShowsMiniButton`（默认开）下
  只看 `view.buttonShown` —— 没浮就只 `showButtonState()`（**不执行 `singleTap`，面板不弹**），
  已浮才 `hideButtonState() + performTapAction()`（这时才开面板）。
- **点击事件本身照旧记录**：单击/双击/长按的时序还在 `FloatingView.handleTap()`，
  配了双击时单击依旧延迟 `DoubleTapTimeout` 再说，`onBallTap()` 只是它的一个结果。
- 2.6s 没下文就自己收回成球（`BUTTON_SHOW_MS`，收 130ms）；拖球、开面板、隐藏、`refresh` 都先收回。
- **按钮浮着这段时间算"活动态"**：`applyIdleLook()` 里一看到按钮还在就把闲置点往后推，绝不把球变半透明、
  更不贴边藏半颗（否则会出现"球已经灰了/缩到屏幕外，按钮还亮着"）；按钮收回动画结束时 `restartIdleTimer()`，
  半透明 + 贴边半隐的闲置逻辑从那一刻重新计时，跟没浮按钮时完全一样。
- 设置页「单击先弹小按钮」关掉 = 退回"点了直接执行"的老行为。

**② 上/下/左/右四个滑动事件**

- `Config` 新增 `swipeUp / swipeDown / swipeLeft / swipeRight`（默认全 `NONE`），设置页「悬浮球」卡片里四行可绑定。
- 判定放在 `ACTION_UP`（`FloatingView.trySwipe`）：位移 > 球径 1.15 倍、按下到松手 < 450ms、
  主轴 / 副轴 ≥ 1.35，且那个方向**确实绑了动作**才算滑动。判成滑动后调 `onBallDragAbort(startX, startY)`
  把球放回按下时的位置（**不吸附、不写配置**），再执行该方向的动作。
- 所以"没绑的方向 / 慢慢拖 / 斜着拖"都还是老的拖球 + 吸附，习惯不变；四个方向全默认不绑 = 行为完全等同 1.13。

**③ 开合动画：一条进度 + 两条开源曲线（设置页可换）**

1.13 的入场是"面板一出现就 100%，只有格子淡入"，1.14 把**整体 morph 也纳入同一条进度**，
开合都只跑一个 `panelMorph`（窗口 alpha/scale/尺寸依旧恒为 1，一行都没碰）：

| | 1.13 | 1.14 |
|---|---|---|
| 弹出 | 第一帧就是满尺寸不透明，只有格子依次淡入 | `panelMorph` 0→1：**从面板自己的中心**、从 86% 放大到 100%（`PANEL_OPEN_MIN`），格子延后到进度 35% 才开始亮 |
| 收起 | 朝球心缩到 42% + 淡出，200ms 固定 | 同方向，但时长跟设置联动（`animMs × 0.8`，夹 120~240ms），曲线可换 |
| 透明度 | 线性 `alpha = morph` | `alpha = √morph`：进度 25% 就有 50% 不透明 —— 低进度段不再"虚成一层"（那正是被读成闪的原因） |

- **开合用不同锚点**是这版的关键：弹出锚在面板中心（只放大 14%，读作 pop），收起锚在球心（读作"收进球里"）。
  上一版两个方向共用一个"从 42% 长起来"的映射，用户直接读成"面板打开的时候不就是 100% 吗，为什么缩到一半又要放大"。
- 曲线（`Config.panelAnimCurve`，设置页「开合动画曲线」）：
  - `STANDARD`（默认，Material 3 强调曲线）：弹出 `cubic-bezier(0.05,0.7,0.1,1)`、收起 `(0.3,0,0.8,0.15)`；
  - `LINEAR`：两端都用 `LinearInterpolator`；
  - `EASE_IN_OUT`（慢入慢出）：`(0.42,0,0.58,1)`；
  - `DECELERATE`（快入慢停）：弹出 `(0,0,0.2,1)`、收起 `(0.4,0,1,1)`。
- 时长：弹出 `animMs × 1.1`（默认 240 → 264ms，夹 150~320ms），收起 `animMs × 0.8`（→192ms，夹 120~240ms）。
  `animMs = 0` 时两边都直接到位，不播动画。
- 展开过程中 `inputArmedAt` 直接压到动画结束（+180ms），中途的连点不会点到格子上。

**验证**（API 33 模拟器 1080×2340，`v1.16-20270101-2311`；慢速连拍用 `animator_duration_scale 8~20`）：

| 项目 | 结果 |
|---|---|
| 第一下只浮按钮、不弹面板 | 点球 0.7s 截图：球仍在 (495,1171)，球面上浮出蓝环按钮（九宫格图标），**面板没有出现** |
| 第二下点按钮才开面板 | 再点一下 → 九宫格面板弹出（音量/截图/收藏…），球窗同时收起 |
| 按钮态自己收回 | 停手 2.6s → 按钮收成球；此时再点仍是"先浮按钮"，不会因为"刚才点过"就直接开面板 |
| 慢速连拍 | 帧序列：球 → 按钮浮在球上（球身还在）→ …→ 收回球；没有"球变成了按钮"那种整颗换掉的样子 |
| 上滑（已绑 `OPEN_MENU`） | 200ms 上划 → 面板展开，**球仍在原位**（没被吸附到边缘） |
| 右滑（未绑） | 不执行动作，球拖走后吸附右边缘（旧行为不变） |
| 开合动画 | 弹出 86%→100% 从面板中心 pop、收起朝球心 42% 缩淡；`alpha=√morph`、格子只淡入不缩放，全程无白底帧 |
| 闲置半透明 + 按钮态互斥（1.17） | `dimWhenIdle=1, halfHideDelayMs=1200` 时：闲置 → 球半透明；点一下 → 球立刻恢复不透明且按钮浮出（0.6s 截图，球不灰）；2.6s 按钮收回后球仍不透明；再过 1.2s 才重新半透明 —— 闲置逻辑没被按钮态永久顶掉 |
| 贴边半隐时点球（1.17） | `ballX=1.0` 半隐 → 点在露出的半颗上：球立刻弹回整颗、按钮完整浮在屏幕内（有一半落到屏幕外就不对了）；3.6s 后按钮收回、球回到贴边半隐 + 半透明 |

### 3.28 1.18：全屏 / 名单自动隐藏真的能藏住了

现象："进游戏全屏了球还在""勾了名单里的应用，球藏一下就又回来"。查下来是四个叠加的坑，全在"判定不可靠 + 恢复太急"上：

1. **收不到"进全屏"的事件**：`accessibility_service.xml` 只订阅了 `typeWindowStateChanged`，
   而代码里处理全屏的 `TYPE_WINDOWS_CHANGED` 分支因此永远不会被调用 → 订阅补成
   `typeWindowStateChanged|typeWindowsChanged`。
2. **系统栏判定不看高度**：`hasSystemBars()` 原来只问"窗口列表里有没有 `TYPE_SYSTEM` 窗口"，
   可很多 ROM 连全屏时都会留一个 0 高的系统窗 → 永远判成"有系统栏"，永不判全屏。
   改成"`TYPE_SYSTEM` 窗口高度 > 1dp 才算系统栏"。
3. **恢复显示太急（这才是名单也藏不住的主因）**：`setAutoHidden(false)` 原来一收到"不用隐藏"
   就立刻 `showBall()`，而窗口事件里的包名经常被输入法、搜索浮层、系统对话框顶掉一次
   （模拟器实测：`fg=…nexuslauncher inList=true → hidden=true`，紧接着一条
   `fg=…googlequicksearchbox inList=false → hidden=false`，球当场被放回来）。
   现在恢复要**等 900ms 确认**（`AUTO_SHOW_CONFIRM_MS`）才显示，期间又判定要隐藏就作废；
   并且**前台包名只认 `TYPE_WINDOW_STATE_CHANGED`**（真正换界面/换应用），
   不再被 `TYPE_WINDOWS_CHANGED` 里"刚加进来的那个临时窗口"带跑。
4. **手动唤出豁免一挂就是一整局**：`manualOverride` 原来只在"前台应用变了"时清，
   现在进全屏那一刻（`fullscreen && !lastFullscreen`）也清，避免"手动叫出一次之后整局都不隐藏"。

不改任何显隐动画，只动判定与时机；`autoHideFullscreen` 与 `hideInApps` 的语义没变。

**验证**（API 33 模拟器，`v1.18-20270102-0118`，`logcat -s TAHIDE:V`，`hideInApps=[launcher]`）：

| 项目 | 结果 |
|---|---|
| 回桌面（名单内）藏球 | `inList=true` → `hidden=true`，此后连续 5 次判定（含搜索浮层事件）**一直 `hidden=true`**，球没再被放回来 |
| 切到名单外的应用（设置） | `inList=false` → 900ms 确认后 `hidden=false`，球正常出现 |
| 普通界面不误判全屏 | 全程 `fullscreen=false`（状态栏 136px 高度被识别到） |

## 4. 已知限制 / 后续可做

1. ~~单窗口方案下窗口尺寸一定会变~~ —— 1.9 已改成「球窗恒定 + 面板独立窗口」，尺寸再也不会变；1.11 又在面板开着时加了一层整屏透明遮罩吃触摸。现在的代价是面板开合要多 add/remove 两个窗口（遮罩 + 面板），实测开合无黑帧、无残留。
2. **收藏应用只能在设置页配置**（原版是长按格子开 `SelectAppActivity`）。这样避免了从服务里拉起 Activity 的复杂度。
3. **亮度写入不会自动切到手动模式**：如果系统开了自动亮度，写入可能被系统覆盖。如需彻底接管，需要同时写 `SCREEN_BRIGHTNESS_MODE`（本实现故意不动，避免改用户的系统设置）。
4. **Wi-Fi / 蓝牙 / 移动数据 / 飞行模式**在 Android 11+ 无公开开关 API，只能是"打开系统面板/设置页"，动作命名已相应调整。
5. 面板里的动作图标仍是手写的 24×24 矢量路径，个别形状是近似示意；球面图标（`BallGlyph`）是单独一套。
6. **长截图能不能截到球取决于 ROM**：`FLAG_SECURE` 在多数 ROM 上是"这张窗口不进截图"，但 AOSP 33 实测会让整次 `screencap` 直接失败；要"宁可不截也不能有球"就打开它，要正常截屏就关掉。开了它以后**录屏/投屏里那块直角黑方块就是打码块本身**（见 3.19），不是动画 bug。
要"截图里没有球、也没有黑块"，用 3.21 的「截图时自动藏球」（长截图干净，单张截图可能有球）。
7. **边缘唤出与手势导航冲突**：系统的返回手势在边缘的优先级高于 overlay 窗口，所以手势导航下请用「双击音量上键」或通知。
8. **球贴在边缘时横向拖动会被系统返回手势截走**（overlay 抢不过 edge-swipe 监视器）。现在用设置里的「位置」卡片改靠左/靠右和高度；球不在边缘时拖动正常。
9. **Shizuku 自愈有前提**：Shizuku 本身得在跑（无线调试/root 授权后它会自己拉起，但被清理后台也会死）。Shizuku 死掉时自愈自动退化成「通知提示」，不会假装成功。
10. **Shizuku 的 shell 通道不是 root**：`am force-stop`、`svc wifi` 这类可用，但改写系统私有数据库、绕过 `FLAG_SECURE` 之类不行。
11. **常驻通知是「最低重要性」，不是静默豁免**：部分 ROM 会把这类通知折叠，掉线时以通知文案/日志为准。
12. **「自启」不等于「无障碍自动开」**：只有 Shizuku 就绪时才能写回 `enabled_accessibility_services`；没有 Shizuku 时开机只会拉起守护并发「已掉线」通知，仍需手动去设置里点一下。
13. **隐藏桌面图标后只能靠外部入口回来**：常驻通知（点按进设置）是唯一入口；如果连通知都被关了，需要 `adb shell pm enable com.local.touchassistant/.ui.Launcher` 或重装。
14. **全屏检测用的是"系统栏窗口高度是否 > 0"**（1.18 起）：连状态栏都自己画、又不动系统窗的 ROM 仍可能误判；名单（`hideInApps`）是最可靠的方式。

---

## 5. 实测记录（API 33 模拟器，1080×2340）

逐项点过一遍，全部正常：

| 场景 | 结果 |
| --- | --- |
| 悬浮球显示 / 拖动 / 松手吸附最近边缘 | 收起 132×132，吸附后贴到左边缘 `x=0` |
| 单击先弹小按钮（1.14 起默认） | 第一下只在球内侧弹出一个 44dp 圆按钮（画的正是单击动作的图标），点它才展开面板；再点球或等 2.6s 自动收起 |
| 上/下滑 ＋ 右滑（1.14） | 上滑（已绑 `OPEN_MENU`）→ 面板展开且**球停在原位不吸附**；右滑（未绑）→ 照旧拖动 + 吸附到右边缘 |
| 单击展开九宫格（球长大成面板） | 面板 550×550，贴边时自动裁到安全区内 |
| 点空白处收起 | 1.11 起走整屏透明遮罩：只收面板，下层应用收不到这一击（1.10 及以前靠 `ACTION_OUTSIDE`，会穿透） |
| 动作面板 → 收藏面板切换 | 原地切换 + 170ms 淡入（见下面 bug 修复） |
| 收藏格启动应用 | 面板收起后拉起对应 App（实测拉起 Chrome） |
| 7 套球面图标切换 | 同心圆（默认）/ 三点 / 橙子 / 小羊 / 猫爪 / 月亮 / 小星星，选中即时生效并把位置/大小配置保留 |
| 闲置后贴边半隐 | 左/右边缘静止 2.4s 后只留半颗；按一下 → 190ms 弹回整颗并同时执行单击动作（开面板） |
| 位置卡片生效 | 设置里「停靠边缘」切靠左/靠右、「垂直位置」滑杆，球即时移动，不需要重启服务 |
| 系统截图时隐身（FLAG_SECURE） | 开启后 `adb exec-out screencap` 在 AOSP 33 上直接 0 字节失败 → 说明该窗口确实被排除在截图之外 |
| 名单应用自动隐藏 | 把 Chrome 加入名单后，Chrome 在前台时球消失；回到桌面自动出现 |
| 双击音量上键唤出 | Chrome 前台（已隐藏）双击音量上键，球回到屏幕上，且不会被自动隐藏立刻收回 |
| 边缘感应条唤出 | 三键导航下从球所在纵向带向内滑可唤出；手势导航下该滑动会被系统返回抢走（已在设置项说明） |
| 截图 | 保存 `Pictures/Screenshots/ta_*.png` 并直接拉起系统分享面板，截图里不含悬浮球自身 |
| 设置页 / 选择动作 / 选择应用弹窗 | 渲染正常，动作项带前置条件说明 |
| 一键构建脚本 | `./build.command` 跑通：clean → `assembleRelease`（release 签名）→ `dist/TouchAssistant-v1.2-*.apk`（9.7MB）+ md5 → 再 clean，`app/build` 被清空 |
| Shizuku 未安装时的降级 | 设置页显示「未安装 · 点这里了解」；点「清理后台」Toast「清理后台需要 Shizuku」，不崩 |
| 新应用图标 | 自适应图标在 App info / 抽屉里渲染正常（深色渐变 + 三环 + 橙心），圆形遮罩下边缘不被切 |
| 球体绘制修正 | 球贴右边时描边/衬边完整（不再出现直角切口）；半隐状态下图标淡出，只剩干净半圆 |
| 七套球面图标 | 挨个截图检查，橙子/小羊/星星重画后都不再被圆边裁掉 |
| 开机自启 | `am broadcast BOOT_COMPLETED` → `KeepAliveService` 起来；清空无障碍后 5s 内被 Shizuku 写回 `com.local.touchassistant/.FloatingService`，`accessibility_enabled=1` |
| 隐藏桌面图标 | 开关打开后 `query-activities MAIN/LAUNCHER` 里查不到本应用，桌面抽屉里消失；关掉后恢复 |
| 半透明 + 半隐 | 白底页面上：完整态球身不透明度 28/255（实心），闲置态 62/255（半透明），且贴边后只剩半圆、图标淡到 45%，两件事同时生效 |
| 闲置触发稳定性 | 开机自启 → 展开面板 → 点外面收起 → 7s 后必半透明 + 半隐；重复 5 轮都成立（旧版第二轮起就再也不缩） |
| 窗口定位 | 冷启动后 `ty=2032` 窗口恒在 `(948,797)`，不再漂移；`originDelta` 不会因为抖动量错累积 |
| 固定签名 | debug 包直接覆盖安装 release 包成功（同一证书）；`apksigner --print-certs` 的 SHA-256 与 `keystore/FINGERPRINT.txt` 一致 |
| 开机自启（1.3 重测） | `am broadcast BOOT_COMPLETED` → `KeepAliveService` 起来、`boot_health.xml` 记下结果「常驻守护: 已拉起; 无障碍: 本已开启」；旧版这一步根本不进（接收器 `exported=false`） |
| 无障碍判定修正 | 系统里写成缩写 `com.local.touchassistant/.FloatingService` 时，1.3 也能认出"本已开启"（旧版拿全名 equals，永远 false） |
| 桌面图标迁移 | 写入 `hideLauncherIcon=true` 且删掉迁移标记后重启进程 → 配置自动改回 false，同时 `setComponentEnabledSetting(ENABLED)` 把入口放回来；`cmd package resolve-activity MAIN/LAUNCHER` 仍能查到 `.ui.Launcher` |
| 面板收起不再横飞 | 60fps 逐帧量面板左边界：534 → 702 → 830 → 949，右边界全程钉在 1075（球右侧），最后落在球的位置；不再从屏幕中间滑过来 |
| 收起换窗瞬间 | 旧版会在画布左上角闪一帧球（就是"飞过来"）；1.3 改成 70ms 淡出 + 换窗 + 110ms 淡入，录制里只剩原地一眨，没有位移 |
| 常驻守护自检 | 开「常驻通知保活」后通知出现（自检 / 暂停）；把 `enabled_accessibility_services` 清空，20s 内通知变「悬浮球已掉线」；写回后 20s 内恢复「悬浮球正在运行」 |
| 收起果冻 + 图标最后出现（1.5） | 60fps 逐帧看：面板一路缩成深色圆 → 收到球的位置 → 图标（同心圆）才亮起来（`screenshots/22-collapse-jelly.png`） |
| 收起尾部深色帧（1.5） | 改前尾部 5 个捕获帧是深色块；现在只有 1 个捕获帧（≈16ms）的空档，之后是 130ms 窗口级淡入；球区 mean 从 13.2 直接跳到 54.5 |
| 黑块复现（1.5 取证） | 把 `secureFromCapture` 打开再录屏 → 窗口 `fl=` 出现 `SECURE`，录屏里立刻出现同样的直角黑块，且 bounds 逐帧放大到整块面板（`screenshots/23-secure-mask.png`）→ 证实那块黑是打码，不是绘制 |

本轮实测中发现并修掉的问题：

1. **面板切换失效**（真实 bug）：`OverlayHost.expand()` 里有 `if (v.phase is Phase.Open) return`，导致"动作面板已展开时点收藏格没反应"。改为 `switchPanel(kind)` 原地换面板，配 170ms `swapPulse` 淡入，不再要求先收起。
2. **收藏格标签被硬截 4 个字**（例：`Chrome` → `Chro`）：改为 `TextUtils.ellipsize` 按格子宽度省略，长名显示成 `Chro…`。
3. **设置页用默认紫色强调色**：主题加 `colorPrimary/colorSecondary/android:colorAccent = #4C8DFF`，和悬浮球图标色统一。
4. 截图会把悬浮球自己拍进去：`View.INVISIBLE` 无效（窗口还留着上一帧 buffer），改用**窗口 alpha**（`params.alpha + updateViewLayout`），截完再恢复。

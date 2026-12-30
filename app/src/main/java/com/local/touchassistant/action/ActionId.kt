package com.local.touchassistant.action

/**
 * 动作表。id 顺序尽量对齐原版 2.38 的 ze.a() 编号，方便对照。
 *
 * 相比原版做了三处精简（详见 README 3.4 的 33→30 对照表）：
 *  - 合并「最高亮度」(24) 和「还原亮度」(25) 为一个可切换动作 BRIGHTNESS；
 *  - 去掉「启动快捷方式」(26) /「启动应用」(27) 两个需要独立选 App Activity 的动作，收藏面板已覆盖该用途；
 *  - 合并两个「收藏应用」入口 (28 面板 / 29 按钮)。
 *
 * 注意区分原版里两个容易混的动作：
 *  - #2 HOME「主页」= performGlobalAction(GLOBAL_ACTION_HOME)，真的回系统桌面；
 *  - #19 OPEN_APP「应用主页」= startActivity(本应用 MainActivity)，是回到本应用自己的页面。
 */
enum class ActionId(val title: String, val short: String) {
    NONE("无", "无"),
    OPEN_MENU("打开菜单", "菜单"),
    HOME("主页", "主页"),
    BACK("返回", "返回"),
    RECENTS("最近任务", "任务"),
    PREVIOUS_APP("上一个应用", "上个"),
    SPLIT_SCREEN("分屏", "分屏"),
    SCREENSHOT("截图", "截图"),
    POWER_MENU("电源菜单", "电源"),
    NOTIFICATIONS("通知面板", "通知"),
    QUICK_SETTINGS("快捷设置", "设置"),
    KEYBOARD_SWITCH("切换输入法", "输入"),
    SYNC_TOGGLE("同步开关", "同步"),
    LOCK_SCREEN("锁屏", "锁屏"),
    LOCATION("位置设置", "位置"),
    WIFI("Wi-Fi 面板", "Wi-Fi"),
    AIRPLANE("飞行模式设置", "飞行"),
    BLUETOOTH("蓝牙设置", "蓝牙"),
    AUTO_ROTATE("自动旋转", "旋转"),
    OPEN_APP("应用主页", "应用"),
    FLASHLIGHT("手电筒", "电筒"),
    MOBILE_DATA("移动数据设置", "数据"),
    VOLUME_PANEL("音量面板", "音量"),
    RING_MODE("响铃/振动/静音", "铃声"),
    BRIGHTNESS("最高亮度/还原", "亮度"),
    FAVORITES_PANEL("收藏应用面板", "收藏"),
    VOLUME_UP("音量 +", "音量+"),
    VOLUME_DOWN("音量 -", "音量-"),
    MUTE("静音切换", "静音"),
    NIGHT_MODE("夜间模式", "夜间"),
    CLEAN_BG("清理后台", "清理"),
    FORCE_STOP("强停当前应用", "强停");

    /** 需要跳到本应用设置页/系统页完成的前置条件说明，没有则为 null */
    val requirementNote: String?
        get() = when (this) {
            AUTO_ROTATE, BRIGHTNESS -> "需要在系统设置里允许「修改系统设置」"
            RING_MODE -> "需要「勿扰访问权限」"
            SPLIT_SCREEN -> "需要 Android 12 及以上"
            WIFI, AIRPLANE, MOBILE_DATA -> "Shizuku 就绪时直接开关，否则打开系统面板"
            BLUETOOTH -> "Android 11 起只能打开对应的系统面板"
            NIGHT_MODE, CLEAN_BG, FORCE_STOP -> "需要 Shizuku（进阶）"
            else -> null
        }

    companion object {
        val selectable: List<ActionId> = entries.toList()
    }
}

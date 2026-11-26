package me.edfork.ohoplus.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ActionCategory {
    NONE,
    NAVIGATION,
    PANEL_DISPLAY,
    TASK,
    TOGGLE,
    LAUNCH,
    COMPOSITE_OVERLAY,
    REGION_CAPTURE,
    MULTI_WINDOW,
    SHELL,
}

@Serializable
enum class ActionId(
    val id: String,
    val category: ActionCategory,
    val requiresSystemOrRoot: Boolean,
) {
    NONE("none", ActionCategory.NONE, false),

    // Navigation & Keys (14)
    KEY_BACK("key_back", ActionCategory.NAVIGATION, true),
    KEY_HOME("key_home", ActionCategory.NAVIGATION, true),
    KEY_RECENTS("key_recent", ActionCategory.NAVIGATION, true),
    KEY_MENU("key_menu", ActionCategory.NAVIGATION, true),
    KEY_SEARCH("key_search", ActionCategory.NAVIGATION, true),
    KEY_FORWARD("key_forward", ActionCategory.NAVIGATION, true),
    VOLUME_UP("key_volumeup", ActionCategory.NAVIGATION, false),
    VOLUME_DOWN("key_volumedn", ActionCategory.NAVIGATION, false),
    VOLUME_MUTE("key_volume_mute", ActionCategory.NAVIGATION, false),
    MEDIA_PLAY_PAUSE("key_media_playpause", ActionCategory.NAVIGATION, false),
    MEDIA_PREVIOUS("key_media_prevsong", ActionCategory.NAVIGATION, false),
    MEDIA_NEXT("key_media_nextsong", ActionCategory.NAVIGATION, false),
    SCREEN_OFF("key_power", ActionCategory.NAVIGATION, true),
    POWER_MENU("global_action", ActionCategory.NAVIGATION, true),

    // Panels & Display (5)
    NOTIFICATION_PANEL("key_notipanel", ActionCategory.PANEL_DISPLAY, true),
    QUICK_PANEL("key_quickpanel", ActionCategory.PANEL_DISPLAY, true),
    SCREENSHOT("screen_capture", ActionCategory.PANEL_DISPLAY, true),
    SCREEN_TIMEOUT_PANEL("screen_timeout", ActionCategory.PANEL_DISPLAY, false),
    COLOR_INVERSION("color_inversion", ActionCategory.PANEL_DISPLAY, true),

    // Tasks (3)
    PREVIOUS_APP("key_alttab", ActionCategory.TASK, true),
    CLOSE_APP("kill_app", ActionCategory.TASK, true),
    TASK_SWITCHER("task_switcher", ActionCategory.TASK, true),

    // System Toggles (13)
    FLASHLIGHT("toggle_flash", ActionCategory.TOGGLE, false),
    AUTO_ROTATION("quick_rotation", ActionCategory.TOGGLE, true),
    ROTATE_LEFT("user_rotation2", ActionCategory.TOGGLE, true),
    ROTATE_RIGHT("user_rotation", ActionCategory.TOGGLE, true),
    BLUETOOTH("quick_bluetooth", ActionCategory.TOGGLE, true),
    WIFI("quick_wifi", ActionCategory.TOGGLE, true),
    HOTSPOT("quick_hotspot", ActionCategory.TOGGLE, true),
    MOBILE_DATA("quick_mobiledata", ActionCategory.TOGGLE, true),
    AIRPLANE_MODE("quick_airplane", ActionCategory.TOGGLE, true),
    NFC("quick_nfc", ActionCategory.TOGGLE, true),
    SOUND_MODE("quick_soundmode", ActionCategory.TOGGLE, true),
    DARK_MODE("quick_nightmode", ActionCategory.TOGGLE, true),
    DND_MODE("quick_dnd", ActionCategory.TOGGLE, true),

    // Launch & Control (4)
    LAUNCH_APP("launch_app", ActionCategory.LAUNCH, false),
    LAUNCH_SHORTCUT("launch_shortcut", ActionCategory.LAUNCH, false),
    ASSISTANT_APP("run_assist", ActionCategory.LAUNCH, true),
    HIDE_HANDLES("handle_hide", ActionCategory.LAUNCH, false),

    // Composite Overlays (8)
    VIRTUAL_TOUCHPAD("touch_assist", ActionCategory.COMPOSITE_OVERLAY, true),
    KEYBOARD_SHORTCUTS("context_menu", ActionCategory.COMPOSITE_OVERLAY, true),
    QUICK_TOOLS("group_control_panel", ActionCategory.COMPOSITE_OVERLAY, false),
    QUICK_LAUNCHER("fast_action", ActionCategory.COMPOSITE_OVERLAY, false),
    WIDGET_POPUP("widget_popup", ActionCategory.COMPOSITE_OVERLAY, false),
    FLOATING_NAV_BUTTONS("show_softkey", ActionCategory.COMPOSITE_OVERLAY, true),
    SCREEN_MAGNIFIER("screen_magnifier", ActionCategory.COMPOSITE_OVERLAY, true),
    SCREEN_RECORDER("screen_recorder", ActionCategory.COMPOSITE_OVERLAY, true),

    // Region Capture (4)
    REGION_CAPTURE_RECT("smartcapture_rect", ActionCategory.REGION_CAPTURE, true),
    REGION_CAPTURE_OVAL("smartcapture_oval", ActionCategory.REGION_CAPTURE, true),
    REGION_CAPTURE_GIF("smartcapture_gif", ActionCategory.REGION_CAPTURE, true),
    REGION_CAPTURE_PIN("smartcapture_pin", ActionCategory.REGION_CAPTURE, true),

    // Multi-Window (4)
    SPLIT_SCREEN("run_split_view", ActionCategory.MULTI_WINDOW, true),
    POPUP_VIEW("run_popup_view", ActionCategory.MULTI_WINDOW, true),
    MINIMIZE_POPUP_VIEW("min_popup_view", ActionCategory.MULTI_WINDOW, true),
    LAUNCH_IN_POPUP("launch_popup", ActionCategory.MULTI_WINDOW, true),

    // Custom Shell (1)
    CUSTOM_SHELL("custom_shell", ActionCategory.SHELL, false),
    ;

    companion object {
        val ALL_IMPLEMENTED_ACTIONS: List<ActionId> = entries.filter { it != NONE }

        fun fromId(id: String): ActionId = entries.firstOrNull { it.id == id } ?: NONE
    }
}

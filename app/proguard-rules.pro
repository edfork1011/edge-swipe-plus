-dontwarn io.github.libxposed.**
-dontwarn de.robv.android.xposed.**
-dontwarn com.oplus.**
-dontwarn android.app.IActivityTaskManager**
-dontwarn android.app.ITaskStackListener**
-dontwarn android.app.TaskStackListener**
-dontwarn android.view.IWindowManager**
-dontwarn android.view.InputMonitor
-dontwarn android.view.InputChannel
-dontwarn android.view.InputEventReceiver
-dontwarn android.hardware.input.InputManagerGlobal
-dontwarn android.hardware.input.IInputManager**
-dontwarn android.os.ServiceManager
-dontwarn android.os.SystemProperties
-dontwarn com.android.internal.statusbar.**

-adaptresourcefilecontents META-INF/xposed/java_init.list

-keepattributes *Annotation*,InnerClasses,Signature

# Xposed / libxposed entry points, hookers, and service IPC
-keep public class me.edfork.ohoplus.engine.hook.ModernXposedEntry {
    public <init>();
    <methods>;
}
-keep public class me.edfork.ohoplus.engine.hook.LegacyXposedEntry {
    public <init>();
    <methods>;
}
-keep class * extends io.github.libxposed.api.XposedModule { *; }
-keep class * implements io.github.libxposed.api.XposedInterface$Hooker { *; }
-keep class * implements de.robv.android.xposed.IXposedHookLoadPackage { *; }
-keep class * extends de.robv.android.xposed.XC_MethodHook { *; }
-keep class io.github.libxposed.service.** { *; }

# Hidden-API callback subclasses invoked by Android SystemUI / framework
-keep class * extends android.view.InputEventReceiver { *; }
-keep class * extends android.app.TaskStackListener { *; }
-keep class * implements android.app.ITaskStackListener { *; }

# Preserve our clean-room engine, ROM adapter, core, and IPC/provider layers intact
# (R8 still shrinks ~19,000 unused third-party UI/SESL/AndroidX library classes)
-keep class me.edfork.ohoplus.engine.** { *; }
-keep class me.edfork.ohoplus.rom.** { *; }
-keep class me.edfork.ohoplus.core.** { *; }
-keep class me.edfork.ohoplus.ipc.** { *; }
-keep class me.edfork.ohoplus.provider.** { *; }
-keep class me.edfork.ohoplus.fluidcloud.** { *; }

# App components referenced by manifest / SystemUI IPC
-keep class me.edfork.ohoplus.OhoApplication { *; }
-keep class me.edfork.ohoplus.service.ShellExecService { *; }
-keep class me.edfork.ohoplus.tile.OhoQsTileService { *; }
-keep class me.edfork.ohoplus.ui.MainActivity { *; }
-keep class me.edfork.ohoplus.ui.WidgetPopupActivity { *; }

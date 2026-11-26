package me.edfork.ohoplus.engine.hook

import android.util.Log
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import me.edfork.ohoplus.engine.SystemUiBootstrap
import java.lang.reflect.Member

class LegacyXposedEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != SystemUiBootstrap.SYSTEMUI_PACKAGE) return
        SystemUiBootstrap.install(LegacyHookBridge(), lpparam.classLoader)
    }

    private class LegacyHookBridge : HookBridge {
        override val frameworkName: String = "LegacyXposed"
        override val apiVersion: Int = 82

        override fun hookMethod(member: Member, interceptor: MethodInterceptor): HookUnregister {
            val unhook = XposedBridge.hookMethod(
                member,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val invocation = object : MethodInvocation {
                            override val member: Member = param.method
                            override val thisObject: Any? = param.thisObject
                            override val args: Array<Any?> = param.args ?: emptyArray()
                            override fun proceed(newArgs: Array<Any?>): Any? =
                                XposedBridge.invokeOriginalMethod(param.method, param.thisObject, newArgs)
                        }
                        try {
                            param.setResult(interceptor.intercept(invocation))
                        } catch (t: Throwable) {
                            param.setThrowable(t)
                        }
                    }
                },
            )
            return object : HookUnregister {
                override fun unhook() {
                    unhook.unhook()
                }
            }
        }

        override fun logInfo(tag: String, msg: String) {
            Log.i(tag, msg)
            XposedBridge.log("[$tag] $msg")
        }

        override fun logError(tag: String, msg: String, tr: Throwable?) {
            Log.e(tag, msg, tr)
            if (tr != null) {
                XposedBridge.log(tr)
            } else {
                XposedBridge.log("[$tag] ERROR: $msg")
            }
        }
    }
}

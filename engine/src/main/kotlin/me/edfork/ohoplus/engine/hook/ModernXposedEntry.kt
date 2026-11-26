package me.edfork.ohoplus.engine.hook

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import me.edfork.ohoplus.engine.SystemUiBootstrap
import java.lang.reflect.Executable
import java.lang.reflect.Member

class ModernXposedEntry : XposedModule() {

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != SystemUiBootstrap.SYSTEMUI_PACKAGE) return
        val bridge = ModernHookBridge(this)
        SystemUiBootstrap.install(bridge, param.classLoader)
    }

    private class ModernHookBridge(
        private val xposed: XposedInterface,
    ) : HookBridge {
        override val frameworkName: String get() = xposed.frameworkName
        override val apiVersion: Int get() = xposed.apiVersion

        override fun hookMethod(member: Member, interceptor: MethodInterceptor): HookUnregister? {
            val executable = member as? Executable ?: return null
            val handle = xposed.hook(executable)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val argsArray = chain.args.toTypedArray()
                    val invocation = object : MethodInvocation {
                        override val member: Member = chain.executable
                        override val thisObject: Any? = chain.thisObject
                        override val args: Array<Any?> = argsArray
                        override fun proceed(newArgs: Array<Any?>): Any? =
                            if (newArgs === argsArray) chain.proceed() else chain.proceed(newArgs)
                    }
                    interceptor.intercept(invocation)
                }
            return object : HookUnregister {
                override fun unhook() {
                    handle.unhook()
                }
            }
        }

        override fun logInfo(tag: String, msg: String) {
            xposed.log(Log.INFO, tag, msg)
        }

        override fun logError(tag: String, msg: String, tr: Throwable?) {
            if (tr != null) {
                xposed.log(Log.ERROR, tag, msg, tr)
            } else {
                xposed.log(Log.ERROR, tag, msg)
            }
        }
    }
}

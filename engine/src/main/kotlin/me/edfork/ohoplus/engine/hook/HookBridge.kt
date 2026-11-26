package me.edfork.ohoplus.engine.hook

import java.lang.reflect.Member

interface HookUnregister {
    fun unhook()
}

interface MethodInvocation {
    val member: Member
    val thisObject: Any?
    val args: Array<Any?>
    fun proceed(newArgs: Array<Any?> = args): Any?
}

fun interface MethodInterceptor {
    fun intercept(invocation: MethodInvocation): Any?
}

interface HookBridge {
    val frameworkName: String
    val apiVersion: Int
    fun hookMethod(member: Member, interceptor: MethodInterceptor): HookUnregister?
    fun logInfo(tag: String, msg: String)
    fun logError(tag: String, msg: String, tr: Throwable? = null)
}

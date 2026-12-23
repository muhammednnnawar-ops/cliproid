package com.cliproid.app.shizuku

import android.content.ClipData
import android.content.Context
import android.content.IOnPrimaryClipChangedListener
import android.os.IBinder
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.lang.reflect.Method

class ShizukuClipboardBridge(
    private val context: Context,
    private val onClipChanged: () -> Unit
) {
    private var iClipboard: Any? = null
    private var getPrimaryClipMethod: Method? = null
    private var removeListenerMethod: Method? = null
    private var listenerStub: IOnPrimaryClipChangedListener.Stub? = null

    @Volatile
    var isAttached: Boolean = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    @Synchronized
    fun attach(): Boolean {
        detach()
        if (!Shizuku.pingBinder()) {
            lastError = "Shizuku غير شغال"
            return false
        }

        return try {
            val rawBinder = SystemServiceHelper.getSystemService("clipboard")
                ?: throw IllegalStateException("تعذر الوصول لخدمة clipboard")
            val wrappedBinder = ShizukuBinderWrapper(rawBinder)

            val stubClass = Class.forName("android.content.IClipboard\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val service = asInterface.invoke(null, wrappedBinder)
                ?: throw IllegalStateException("تعذر إنشاء واجهة IClipboard")

            val methods = service.javaClass.methods
            val addMethod = methods.firstOrNull { it.name == "addPrimaryClipChangedListener" }
                ?: throw NoSuchMethodException("addPrimaryClipChangedListener غير موجودة")
            val removeMethod = methods.firstOrNull { it.name == "removePrimaryClipChangedListener" }
            val getMethod = methods.firstOrNull {
                it.name == "getPrimaryClip" && it.returnType == ClipData::class.java
            } ?: methods.firstOrNull { it.name == "getPrimaryClip" }
                ?: throw NoSuchMethodException("getPrimaryClip غير موجودة")

            val stub = object : IOnPrimaryClipChangedListener.Stub() {
                override fun dispatchPrimaryClipChanged() {
                    onClipChanged()
                }
            }

            val addArgs = buildArgs(addMethod.parameterTypes, stub)
            addMethod.invoke(service, *addArgs)

            iClipboard = service
            getPrimaryClipMethod = getMethod
            removeListenerMethod = removeMethod
            listenerStub = stub
            isAttached = true
            lastError = null
            true
        } catch (t: Throwable) {
            val root = t.cause ?: t
            lastError = "${root.javaClass.simpleName}: ${root.message ?: "خطأ غير معروف"}"
            isAttached = false
            iClipboard = null
            listenerStub = null
            false
        }
    }

    @Synchronized
    fun detach() {
        val service = iClipboard
        val removeMethod = removeListenerMethod
        val stub = listenerStub
        if (service != null && removeMethod != null && stub != null) {
            runCatching {
                val args = buildArgs(removeMethod.parameterTypes, stub)
                removeMethod.invoke(service, *args)
            }
        }
        isAttached = false
        iClipboard = null
        getPrimaryClipMethod = null
        removeListenerMethod = null
        listenerStub = null
    }

    fun readCurrentClip(skipSensitive: Boolean): String? {
        val service = iClipboard ?: return null
        val method = getPrimaryClipMethod ?: return null

        return try {
            val args = buildArgs(method.parameterTypes, null)
            val clip = method.invoke(service, *args) as? ClipData ?: return null
            extractTextFromClip(clip, skipSensitive)
        } catch (t: Throwable) {
            val root = t.cause ?: t
            lastError = "${root.javaClass.simpleName}: ${root.message ?: "فشل قراءة الحافظة"}"
            null
        }
    }

    fun extractTextFromClip(clip: ClipData, skipSensitive: Boolean): String? {
        if (clip.itemCount <= 0) return null

        if (skipSensitive) {
            val isSensitive = clip.description?.extras?.getBoolean(
                "android.content.extra.IS_SENSITIVE",
                false
            ) == true
            if (isSensitive) return null
        }

        val item = clip.getItemAt(0) ?: return null
        val text = item.text?.toString()
            ?: runCatching { item.coerceToText(context)?.toString() }.getOrNull()
        return text?.takeIf { it.isNotBlank() }
    }

    private fun buildArgs(
        paramTypes: Array<Class<*>>,
        listener: IOnPrimaryClipChangedListener?
    ): Array<Any?> {
        var stringIndex = 0
        return Array(paramTypes.size) { i ->
            val type = paramTypes[i]
            when {
                listener != null && type.isAssignableFrom(listener.javaClass) -> listener
                type == String::class.java -> {
                    val value = if (stringIndex == 0) CALLING_PACKAGE else null
                    stringIndex++
                    value
                }
                type == Int::class.javaPrimitiveType || type == Int::class.javaObjectType -> 0
                type == Boolean::class.javaPrimitiveType || type == Boolean::class.javaObjectType -> false
                type == Long::class.javaPrimitiveType || type == Long::class.javaObjectType -> 0L
                else -> null
            }
        }
    }

    companion object {
        private const val CALLING_PACKAGE = "com.android.shell"
    }
}

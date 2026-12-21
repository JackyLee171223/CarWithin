package com.cfmoto.carwithin

import android.app.Notification
import android.content.pm.PackageManager
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * 通知转发服务：监听系统通知，按白名单过滤后把内容送入 [NotificationBubble] 队列。
 * 需在系统「通知使用权」设置里授权本应用后才会收到回调。
 */
class NotificationForwardService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        // 系统可能在 ProjectionService 之前就绑定本服务，这里重读一次持久化配置，
        // 保证开关/白名单不会因初始化顺序被当成默认值（全关、空白名单）。
        NotificationBubble.init(this)
        NotificationBubble.listenerConnected = true
        NotificationBubble.listenerStatus = "已连接"
        NotificationBubble.note("通知监听已连接")
        Log.i(TAG, "通知监听已连接")
        // 绑定成功时把当前通知栏里已有的消息补抓一遍：
        // 用户常常是先收到消息、再连上仪表/打开开关，只等 onNotificationPosted 就抓不到历史消息。
        runCatching {
            val active = getActiveNotifications()
            NotificationBubble.note("活跃通知 ${active?.size ?: 0} 条")
            NotificationBubble.listenerStatus = "已连接 · 活跃通知 ${active?.size ?: 0} 条"
            active?.forEach { sbn -> runCatching { handle(sbn, fromHistory = true) } }
        }.onFailure { NotificationBubble.note("补抓失败：" + (it.message ?: it.javaClass.simpleName)) }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        NotificationBubble.listenerConnected = false
        NotificationBubble.listenerStatus = "已断开"
        NotificationBubble.note("通知监听已断开")
        Log.i(TAG, "通知监听已断开")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = handle(sbn, fromHistory = false)

    /** 新通知回调与"绑定后补抓历史通知"共用同一套过滤逻辑。 */
    private fun handle(sbn: StatusBarNotification, fromHistory: Boolean) {
        val cfg = NotificationBubble.config
        val pkg = sbn.packageName ?: return
        // 在任何过滤之前留痕：日志里出现这行就说明系统已绑定监听服务并在投递通知。
        val tag = if (fromHistory) "补抓通知" else "收到通知"
        NotificationBubble.note("$tag [$pkg] 开关=${cfg.enabled} 常驻=${sbn.isOngoing}")
        Log.i(TAG, "$tag [$pkg] 开关=${cfg.enabled} 常驻=${sbn.isOngoing}")
        if (!cfg.enabled) return
        if (pkg == applicationContext.packageName) return           // 忽略自身
        // 白名单为空 = 转发全部（与设置页文案一致）；非空时按包名过滤。
        if (cfg.whitelist.isNotEmpty() && pkg !in cfg.whitelist) return

        // 忽略常驻通知（导航/音乐/系统），这类 ongoing 通知会一直刷屏。
        if (sbn.isOngoing) return
        val notification = sbn.notification ?: return
        val extras: Bundle = notification.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT))?.toString().orEmpty()
        // 对话/群消息走 MessagingStyle，正文在 EXTRA_MESSAGES 里。
        val body = if (text.isBlank()) extractMessaging(extras) else text
        if (title.isBlank() && body.isBlank()) return

        val appName = loadAppName(pkg)
        val accent = accentFor(pkg)
        NotificationBubble.post(
            NotificationItem(pkg, appName, title.ifBlank { appName }, body, accent)
        )
        NotificationBubble.note("转发通知 [$appName] $title / $body")
        Log.i(TAG, "转发通知 [$appName] $title / $body")
    }

    /** MessagingStyle 通知：取最后一条消息的文本。 */
    private fun extractMessaging(extras: Bundle): String {
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return ""
        val last = messages.lastOrNull() as? Bundle ?: return ""
        return last.getCharSequence("text")?.toString().orEmpty()
    }

    private fun loadAppName(pkg: String): String = try {
        val pm: PackageManager = applicationContext.packageManager
        val info = pm.getApplicationInfo(pkg, 0)
        pm.getApplicationLabel(info).toString()
    } catch (_: Exception) {
        pkg.substringAfterLast('.')
    }

    /** 用包名哈希挑一个稳定的强调色。 */
    private fun accentFor(pkg: String): Int {
        val colors = NotificationConfig.COLOR_PRESETS
        val idx = (pkg.hashCode() and Int.MAX_VALUE) % colors.size
        return colors[idx]
    }

    companion object {
        private const val TAG = "CarWithinNotify"
    }
}

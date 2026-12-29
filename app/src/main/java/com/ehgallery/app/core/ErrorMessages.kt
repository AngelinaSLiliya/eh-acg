package com.ehgallery.app.core

import com.ehgallery.app.data.dedupe.PauseException
import com.ehgallery.app.data.net.EhAuthException
import com.ehgallery.app.data.net.EhException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Converts internal failures into short, actionable Chinese messages. Never
 * include cookie values, passwords or raw response bodies here.
 */
fun Throwable.toUserMessage(): String = when (this) {
    is EhException.Validation -> message ?: "输入内容有误。"
    is EhException.NotLoggedIn -> "尚未登录或登录状态已失效，请先登录。"
    is EhException.Cloudflare -> "站点要求完成人机验证。请稍后重试，或在登录页使用“网页登录”。"
    is EhException.RateLimited -> "站点暂时限制访问（请求过快，或当前网络出口被临时限流/封禁）。请等待几分钟再试；如正在使用 VPN，可尝试切换节点。"
    is EhException.Http -> when (code) {
        401, 403 -> "访问被拒绝（HTTP $code）。请确认系统 VPN 可用；也可能是站点风控，请在登录页尝试“网页登录”。"
        404 -> "页面不存在（404），该画廊可能已被删除。"
        429 -> "请求过于频繁（HTTP 429），请等待一会儿再试。"
        in 500..599 -> "站点服务器暂时出错（HTTP $code），请稍后重试。"
        else -> "请求失败（HTTP $code），请稍后重试。"
    }
    is EhException.Parse -> message?.takeIf { it.isNotBlank() } ?: "页面解析失败，站点结构可能已更新。"
    is EhException.Site -> message?.takeIf { it.isNotBlank() } ?: "站点返回了错误信息。"
    is EhException.Network -> when (val cause = cause) {
        is PauseException -> "站点请求已暂停：" + cause.reason.ifBlank { "站点限速或临时封禁" } + "。请稍后再试（可在 设置 → 推荐 → 合并重复 提前恢复）。"
        is UnknownHostException -> "无法解析域名，请检查系统 VPN/代理是否已连接。"
        is SocketTimeoutException -> "连接超时，请检查网络或系统 VPN 后重试。"
        is SSLException -> "安全连接失败（TLS），请检查系统时间与 VPN/代理设置。"
        is ConnectException -> "无法连接服务器，请检查系统 VPN/代理是否已连接。"
        else -> "网络连接失败，请检查系统 VPN/代理后重试。"
    }
    is EhAuthException -> message?.takeIf { it.isNotBlank() } ?: "登录失败，请检查账号和密码。"
    is UnknownHostException -> "无法解析域名，请检查网络或系统 VPN。"
    is SocketTimeoutException -> "连接超时，请检查网络后重试。"
    is SSLException -> "安全连接失败，请检查系统时间与 VPN/代理设置。"
    is IOException -> "网络连接失败，请检查系统 VPN/代理后重试。"
    else -> message?.takeIf { it.isNotBlank() } ?: "发生未知错误，请重试。"
}

package com.ehgallery.app.core

import com.ehgallery.app.data.model.DiagnosticAdvice
import com.ehgallery.app.data.model.DiagnosticIssue

/**
 * Plain-language meaning and fixes for each diagnostic failure kind. Kept in
 * `core` (no Android dependencies) so it can be unit-tested and reused by the
 * settings screen. The UI shows these right under a failed diagnostic step.
 */
object DiagnosticExplanations {
    private const val VPN_APPS =
        "确认 VPN 为全局/VPN 模式；分应用代理里勾选 EH Acg（调试版为 EH Acg Debug），规则/分流模式把 e-hentai.org、forums.e-hentai.org、ehgt.org、*.hath.network 加入代理。"

    fun site(issue: DiagnosticIssue): DiagnosticAdvice = when (issue) {
        DiagnosticIssue.DNS -> DiagnosticAdvice(
            meaning = "手机没能把 e-hentai.org 解析成 IP 地址，请求还没发到站点。",
            solutions = listOf(
                "确认 VPN 已连接，等 2–5 秒后重新诊断。",
                "关闭系统“私人 DNS”（或设为自动），VPN 的 DNS 设为自动/8.8.8.8。",
                "切换 VPN 节点或重启 VPN 后重试。",
            ),
        )

        DiagnosticIssue.TIMEOUT -> DiagnosticAdvice(
            meaning = "已尝试连接 e-hentai.org，但在限定时间内没有完成（连接 15 秒、读取 30 秒、整次 60 秒）。常见于节点慢、刚切网络或 VPN 还没稳定。",
            solutions = listOf(
                "等 5–10 秒后再点“重新诊断”。",
                "切换 VPN 节点/协议，或开关一次飞行模式。",
                VPN_APPS,
            ),
        )

        DiagnosticIssue.CONNECT -> DiagnosticAdvice(
            meaning = "无法与 e-hentai.org 建立连接，请求没有到达站点。通常是 App 的流量没走 VPN，或节点/端口不可用。",
            solutions = listOf(
                "检查 VPN 是否开启，并选全局/VPN 模式。",
                "分应用代理里勾选 EH Acg（调试版为 EH Acg Debug）；规则/分流模式把 e-hentai.org 加入代理。",
                "换一个节点后重试；刚连上 VPN 时等几秒再诊断。",
            ),
        )

        DiagnosticIssue.TLS -> DiagnosticAdvice(
            meaning = "已经连上服务器，但 HTTPS 握手或证书校验失败。常见于手机时间不准，或 VPN/代理对加密连接有干扰。",
            solutions = listOf(
                "打开系统“自动设置时间”，确认日期时间正确。",
                "换一个 VPN 节点或协议后重试。",
                "关闭会拦截 HTTPS 的安全软件/代理后再试。",
            ),
        )

        DiagnosticIssue.NETWORK -> DiagnosticAdvice(
            meaning = "请求过程中网络中断（连接被重置等）。常见于 VPN 刚断开、切换 Wi-Fi/移动数据，或出口不稳定。",
            solutions = listOf(
                "确认 VPN 仍在线，等几秒后重新诊断。",
                "开关一次飞行模式，或切换 Wi-Fi/移动数据。",
                "换节点后重试。",
            ),
        )

        DiagnosticIssue.CLOUDFLARE -> DiagnosticAdvice(
            meaning = "已连上站点，但 Cloudflare 要求人机验证，而不是返回页面。常见于 VPN/代理出口 IP 被风控；这不是网络不通。",
            solutions = listOf(
                "换一个 VPN 节点/地区，或等 1–2 分钟再试。",
                "在登录页用“网页登录”完成验证（会把验证通过后的 Cookie 导入 App）。",
                "不要连续反复诊断或刷新，可能加重风控。",
            ),
        )

        DiagnosticIssue.LOGIN_REQUIRED -> DiagnosticAdvice(
            meaning = "站点跳转到了登录页，而不是返回首页内容。可能是登录状态失效，或当前网络/节点被要求登录。",
            solutions = listOf(
                "在登录页用“网页登录”完成登录（如有 Cloudflare 验证也在 WebView 中完成）。",
                "如果已经登录，可在设置里退出后重新登录。",
                "换一个 VPN 节点后再试，并用手机浏览器打开 e-hentai.org 对照。",
            ),
        )

        DiagnosticIssue.HTTP_403 -> DiagnosticAdvice(
            meaning = "站点返回 HTTP 403：请求被站点或 Cloudflare 拒绝。常见于出口 IP 被风控/封禁，或需要人机验证。",
            solutions = listOf(
                "换 VPN 节点/地区，或等待几分钟后重试。",
                "在登录页用“网页登录”尝试完成验证。",
                "用手机浏览器在同一 VPN 下打开 e-hentai.org，对照是否也被拒绝。",
            ),
        )

        DiagnosticIssue.HTTP_429 -> DiagnosticAdvice(
            meaning = "站点返回 HTTP 429：当前出口 IP 的请求太频繁，被限流。",
            solutions = listOf(
                "等 1–5 分钟后再试。",
                "不要连续点“重新诊断”或快速翻页。",
                "共享 VPN 出口更容易被限流，换节点通常恢复更快。",
            ),
        )

        DiagnosticIssue.HTTP_5XX -> DiagnosticAdvice(
            meaning = "站点返回 5xx：站点服务器或 Cloudflare 临时故障，通常不是你这边的问题。",
            solutions = listOf(
                "稍等一会儿重试。",
                "用浏览器访问 e-hentai.org，确认是否站点故障。",
                "浏览器也打不开时等待站点恢复；换节点通常无效。",
            ),
        )

        DiagnosticIssue.HTTP_OTHER -> DiagnosticAdvice(
            meaning = "站点返回了非预期的 HTTP 状态（如 401/404）。请求到达了站点，但被拒绝或页面不存在。",
            solutions = listOf(
                "重新诊断；确认 App 为最新版本。",
                "若持续出现，把诊断截图反馈给开发者。",
            ),
        )

        DiagnosticIssue.RATE_LIMITED_PAGE -> DiagnosticAdvice(
            meaning = "站点返回了“访问过快 / 临时封禁”提示页（如 opening pages too fast、temporarily banned），当前出口 IP 被限流。应用以前会把它显示成不可达或解析失败。",
            solutions = listOf(
                "等 1–5 分钟（临时封禁可能更久）再试。",
                "换一个 VPN 节点/出口，通常恢复更快。",
                "刚读图/翻页或连续操作后别立刻诊断；也不要在 App 外同时大量打开站点页面。",
            ),
        )

        DiagnosticIssue.PARSE_ERROR -> DiagnosticAdvice(
            meaning = "拿到了页面，但不是预期的画廊列表：可能是站点验证/限流/错误页，或站点改版。网络本身可能没问题。",
            solutions = listOf(
                "等几秒后重新诊断，或换 VPN 节点。",
                "用浏览器打开 e-hentai.org，看是否要求验证或提示访问过快。",
                "若持续出现，把诊断截图反馈给开发者（可能需要适配站点改版）。",
            ),
        )

        DiagnosticIssue.NOT_IMAGE -> DiagnosticAdvice(
            meaning = "站点返回的内容不是网页（可能是验证页或错误响应）。",
            solutions = listOf(
                "重新诊断；换 VPN 节点后重试。",
                "用浏览器打开 e-hentai.org 对照；持续出现请反馈截图。",
            ),
        )

        DiagnosticIssue.SITE_MESSAGE -> DiagnosticAdvice(
            meaning = "站点返回了错误页面（详情里是站点给出的原文）。",
            solutions = listOf(
                "按详情中的提示等待或换节点。",
                "稍后重试；若持续出现，把截图反馈给开发者。",
            ),
        )

        DiagnosticIssue.UNKNOWN -> DiagnosticAdvice(
            meaning = "请求失败，但原因没有归类。",
            solutions = listOf(
                "稍后重新诊断，并检查 VPN/网络是否稳定。",
                "把诊断详情或截图反馈给开发者。",
            ),
        )
    }

    fun cover(issue: DiagnosticIssue): DiagnosticAdvice = when (issue) {
        DiagnosticIssue.DNS,
        DiagnosticIssue.TIMEOUT,
        DiagnosticIssue.CONNECT,
        DiagnosticIssue.TLS,
        DiagnosticIssue.NETWORK,
        -> DiagnosticAdvice(
            meaning = "站点首页正常，但封面图片域名没有走通。封面通常来自 ehgt.org 或 *.hath.network（可能是非 443 端口）。",
            solutions = listOf(
                "把 VPN 设为全局/VPN 模式；规则/分流模式请把 ehgt.org、*.hath.network 加入代理（注意非 443 端口）。",
                "分应用代理里勾选 EH Acg（调试版为 EH Acg Debug）。",
                "换节点并等几秒后重新诊断；也可先回首页看封面是否能加载。",
            ),
        )

        DiagnosticIssue.CLOUDFLARE -> DiagnosticAdvice(
            meaning = "封面图床返回了人机验证页而不是图片（常见于出口 IP 被风控）。",
            solutions = listOf(
                "换 VPN 节点/地区后重新诊断。",
                "确认 ehgt.org 与 *.hath.network 都走代理（含非 443 端口）。",
            ),
        )

        DiagnosticIssue.LOGIN_REQUIRED -> DiagnosticAdvice(
            meaning = "封面请求被跳转到了登录/验证页面，而不是返回图片。",
            solutions = listOf(
                "在登录页用“网页登录”完成登录/验证后再诊断。",
                "换 VPN 节点/地区后重试。",
            ),
        )

        DiagnosticIssue.HTTP_403 -> DiagnosticAdvice(
            meaning = "封面请求返回 HTTP 403：图床拒绝了当前出口 IP（风控或防盗链）。",
            solutions = listOf(
                "换 VPN 节点/地区后重新诊断。",
                "确认 ehgt.org 与 *.hath.network 都走代理（含非 443 端口）。",
            ),
        )

        DiagnosticIssue.HTTP_429 -> DiagnosticAdvice(
            meaning = "封面图床返回 HTTP 429：当前出口请求太频繁。",
            solutions = listOf(
                "等 1–2 分钟再重新诊断。",
                "换节点通常恢复更快。",
            ),
        )

        DiagnosticIssue.HTTP_5XX -> DiagnosticAdvice(
            meaning = "封面图床返回 5xx：图床临时故障，或该节点被挡。",
            solutions = listOf(
                "稍后重试；换 VPN 节点后再诊断。",
                "若站点首页也异常，参考站点那条的建议。",
            ),
        )

        DiagnosticIssue.HTTP_OTHER -> DiagnosticAdvice(
            meaning = "封面请求返回了非图片响应（详情里有 HTTP 状态与 Content-Type）。可能是图床重定向到错误/验证页，或该封面已失效。",
            solutions = listOf(
                "重新诊断（会重新取一张当前封面）。",
                "换 VPN 节点；确认 ehgt.org 与 *.hath.network 都走代理。",
                "回首页看其他封面能否加载，以判断是否只是单张封面失效。",
            ),
        )

        DiagnosticIssue.NOT_IMAGE -> DiagnosticAdvice(
            meaning = "封面地址返回 2xx，但内容不是图片（Content-Type 不是 image/*），多半被验证页/占位页替代。",
            solutions = listOf(
                "重新诊断，或换 VPN 节点/地区。",
                "确认 ehgt.org 与 *.hath.network 走代理（含非 443 端口）。",
                "如果首页封面都不显示，可重启 App 后再试。",
            ),
        )

        DiagnosticIssue.RATE_LIMITED_PAGE -> DiagnosticAdvice(
            meaning = "封面图床返回了限流提示页而不是图片。",
            solutions = listOf(
                "等 1–2 分钟再试；换节点通常恢复更快。",
            ),
        )

        DiagnosticIssue.PARSE_ERROR -> DiagnosticAdvice(
            meaning = "从首页解析出的封面地址无效，无法发起请求。",
            solutions = listOf(
                "重新诊断；确认 App 为最新版本。",
                "若持续出现，把诊断截图反馈给开发者。",
            ),
        )

        DiagnosticIssue.SITE_MESSAGE -> DiagnosticAdvice(
            meaning = "封面请求收到站点/图床的错误信息。",
            solutions = listOf(
                "稍后重新诊断；换 VPN 节点后重试。",
            ),
        )

        DiagnosticIssue.UNKNOWN -> DiagnosticAdvice(
            meaning = "封面请求失败，原因未归类。",
            solutions = listOf(
                "重新诊断；检查 VPN 是否覆盖 ehgt.org 与 *.hath.network。",
                "持续出现请反馈截图。",
            ),
        )
    }
}

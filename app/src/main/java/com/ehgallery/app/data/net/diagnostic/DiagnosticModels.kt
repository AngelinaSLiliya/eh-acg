package com.ehgallery.app.data.net.diagnostic

import com.ehgallery.app.data.model.DiagnosticIssue

/**
 * The four fixed targets of the 1.2 guest network diagnostic.
 *
 * Every target is probed with the strictly cookie-less [GuestHttp] client; the
 * targets are independent of the signed-in account and never read or write the
 * login cookie store.
 */
enum class NetworkTarget(val label: String) {
    /** e-hentai.org home page (gallery list). */
    SITE("e-hentai.org"),

    /** forums.e-hentai.org (guest page; Cloudflare challenge is only a WARN). */
    FORUMS("forums.e-hentai.org"),

    /** ehgt.org cover image (HEAD, then ranged GET fallback). */
    EHGT("ehgt.org"),

    /** A real `*.hath.network` node discovered from a gallery sprite URL. */
    HATH("*.hath.network"),
}

enum class TargetStatus {
    OK,
    WARN,
    FAIL,
    SKIPPED,
}

/**
 * Result of probing one [NetworkTarget].
 *
 * @property detail short, user-facing Chinese explanation.
 * @property issue classification for the UI's explanation/advice card; `null`
 *   when the target is healthy (or, for [TargetStatus.SKIPPED], when nothing
 *   was actually tested).
 * @property retried true when a transient failure was retried at least once
 *   (manual diagnostics only; startup diagnostics never retry).
 * @property durationMs wall time spent on this target (including retries and,
 *   for HATH, discovery of the real node).
 * @property hostShown the real image host that was probed: the cover host for
 *   EHGT and the actual `host[:port]` for HATH. `null` for SITE/FORUMS and for
 *   HATH when no real node was found.
 */
data class TargetResult(
    val target: NetworkTarget,
    val status: TargetStatus,
    val detail: String,
    val issue: DiagnosticIssue? = null,
    val retried: Boolean = false,
    val durationMs: Long = 0L,
    val hostShown: String? = null,
)

/**
 * Complete result of one four-target guest diagnostic run.
 *
 * @property targets one row per [NetworkTarget], in [NetworkTarget.entries]
 *   order. Rows that did not finish before the overall timeout are present as
 *   [TargetStatus.SKIPPED] with a timeout detail.
 * @property checkedAt wall-clock time (`clock()`) at which the run finished.
 * @property startup true when produced by the automatic startup check
 *   (short timeouts, no retries).
 * @property timedOut true when the overall hard time limit fired before every
 *   target finished. The [targets] list then still contains the rows that had
 *   already completed, and the missing rows are `SKIPPED` with
 *   [DiagnosticIssue.TIMEOUT]. A timed-out diagnostic is deliberately treated
 *   as "no startup problem" so the startup prompt is abandoned instead of
 *   popping up late (see [hasStartupProblem]).
 */
data class NetworkDiagnostic(
    val targets: List<TargetResult>,
    val checkedAt: Long,
    val startup: Boolean = false,
    val timedOut: Boolean = false,
) {
    /** Convenience lookup by target; returns the first matching row. */
    fun target(target: NetworkTarget): TargetResult? = targets.firstOrNull { it.target == target }

    /**
     * Startup-prompt decision for this diagnostic.
     *
     * Returns true only when the run completed and [classifyStartupProblem]
     * finds a problem:
     *  - `e-hentai.org` (SITE) is WARN or FAIL;
     *  - FORUMS, EHGT or HATH is FAIL.
     *
     * FORUMS being only a Cloudflare challenge (WARN), EHGT being a cover-only
     * WARN, HATH being SKIPPED or a single-node WARN, and any other WARN on
     * FORUMS/EHGT/HATH do **not** trigger the prompt. A timed-out run
     * ([timedOut] == true) always returns false so the caller abandons the
     * startup prompt (the plan's 10 s hard limit).
     */
    fun hasStartupProblem(): Boolean = !timedOut && startupProblem(targets)

    /**
     * The rows that would be listed in the startup problem dialog: SITE WARN /
     * FAIL and any FAIL on FORUMS/EHGT/HATH. Empty when the run timed out.
     */
    fun startupProblems(): List<TargetResult> =
        if (timedOut) emptyList() else targets.filter(::isStartupProblem)

    companion object {
        /**
         * Same decision as [NetworkDiagnostic.hasStartupProblem] for a finished
         * diagnostic (returns false when [NetworkDiagnostic.timedOut]).
         */
        fun startupProblem(diagnostic: NetworkDiagnostic): Boolean = diagnostic.hasStartupProblem()

        /**
         * Pure truth table over the target rows, ignoring [timedOut]. Prefer
         * [NetworkDiagnostic.hasStartupProblem] for real diagnostics; this
         * overload exists for callers that only hold the row list.
         */
        fun startupProblem(targets: List<TargetResult>): Boolean = classifyStartupProblem(targets)
    }
}

/**
 * Pure per-row startup rule:
 *  - SITE: WARN or FAIL is a problem;
 *  - FORUMS / EHGT / HATH: only FAIL is a problem (WARN, including the forums
 *    Cloudflare challenge and a single-node H@H restriction, is not).
 */
fun isStartupProblem(result: TargetResult): Boolean = when (result.target) {
    NetworkTarget.SITE -> result.status == TargetStatus.WARN || result.status == TargetStatus.FAIL
    NetworkTarget.FORUMS,
    NetworkTarget.EHGT,
    NetworkTarget.HATH,
    -> result.status == TargetStatus.FAIL
}

/** Pure truth table: true when any target row triggers the startup prompt. */
fun classifyStartupProblem(targets: List<TargetResult>): Boolean = targets.any(::isStartupProblem)

package com.phoneuse.agent

/**
 * Where one agent step's time went, logged to logcat ("PhoneUse") to find what makes screen control slow.
 * Model: [firstByteMs] (response headers), [firstOutputMs] (first output item or text) and [modelMs] (whole
 * call, retries included). Tools: [toolMs] for the step's tool calls, of which [settleMs] was spent waiting for
 * the UI to settle ([settle] says how the last wait ended) and [readMs] reading and compressing the screen.
 * [screenChars] is the size of the last screen text sent; [inputChars] the text size of the model input.
 */
data class StepTimings(
    val step: Int,
    val modelMs: Long,
    val firstByteMs: Long? = null,
    val firstOutputMs: Long? = null,
    val inputTokens: Int? = null,
    val inputChars: Int = 0,
    val tools: List<String> = emptyList(),
    val toolMs: Long = 0,
    val settleMs: Long = 0,
    val settle: String? = null,
    val readMs: Long = 0,
    /** Capturing and marking the step's screenshots (see [ToolExecutor]'s vision-first reads). */
    val shotMs: Long = 0,
    val screenChars: Int = 0,
    /** Model calls cancelled and sent again because the screen changed meanwhile (see [Speculation]). */
    val restarts: Int = 0,
) {
    /** Plain-language timing row so the largest source of delay is easy to spot in the overlay log. */
    fun format(): String = buildString {
        append("Step ").append(step).append(" · model ").append(modelMs).append("ms")
        firstByteMs?.let { append(" · first response event ").append(it).append("ms") }
        firstOutputMs?.let { append(" · first model output ").append(it).append("ms") }
        if (restarts > 0) append(" · screen-change retries ").append(restarts)
        append(" · input ")
        inputTokens?.let { append(it).append(" tokens / ") }
        append(inputChars).append(" chars")
        if (tools.isNotEmpty()) {
            append(" · tools ").append(tools.joinToString(" + ")).append(' ').append(toolMs).append("ms")
            append(" · UI settle ").append(settleMs).append("ms")
            settle?.let { append(" (").append(it).append(')') }
            append(" · screen read ").append(readMs).append("ms")
            if (shotMs > 0) append(" · screenshot ").append(shotMs).append("ms")
            append(" · screen text ").append(screenChars).append(" chars")
        }
    }
}

/** Accumulates the settle and screen-read time of tool calls; [ToolExecutor] adds to it, the loop resets it. */
class ToolClock {
    var settleMs = 0L
        private set
    var readMs = 0L
        private set
    var settle: String? = null
        private set
    var screenChars = 0
        private set
    var shotMs = 0L
        private set

    fun reset() {
        settleMs = 0
        readMs = 0
        shotMs = 0
        settle = null
        screenChars = 0
    }

    internal fun settled(ms: Long, how: String?) {
        settleMs += ms
        if (how != null) settle = how
    }

    internal fun shot(ms: Long) {
        shotMs += ms
    }

    internal fun read(ms: Long, chars: Int) {
        readMs += ms
        screenChars = chars
    }
}

package io.legado.app.help.source

import io.legado.app.exception.NoStackTraceException
import kotlin.coroutines.CoroutineContext

internal class SourceCheckHttpException(val code: Int) : NoStackTraceException("HTTP $code")

/** A failed HTTP response must not pass a background check just because its error page parses. */
internal fun checkSourceHttpResponse(code: Int, context: CoroutineContext) {
    if (context[NonInteractiveSourceCheck] != null && code >= 400) {
        throw SourceCheckHttpException(code)
    }
}

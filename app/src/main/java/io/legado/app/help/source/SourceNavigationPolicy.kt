package io.legado.app.help.source

import kotlin.coroutines.CoroutineContext

/** Restrict only the operation carrying this element; parallel reader/login work stays interactive. */
internal object SuppressSourceNavigation : CoroutineContext.Element,
    CoroutineContext.Key<SuppressSourceNavigation> {
    override val key: CoroutineContext.Key<*> get() = this
}

/** Import checks never request foreground login/captcha UI, regardless of reader preferences. */
internal object NonInteractiveSourceCheck : CoroutineContext.Element,
    CoroutineContext.Key<NonInteractiveSourceCheck> {
    override val key: CoroutineContext.Key<*> get() = this
}

internal fun shouldSuppressSourceNavigation(enabled: Boolean, context: CoroutineContext): Boolean =
    context[NonInteractiveSourceCheck] != null || (enabled && context[SuppressSourceNavigation] != null)

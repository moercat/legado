package io.legado.app.model

/** Presets reduce network stages, rather than raising concurrency and overloading the sites. */
enum class SourceCheckPreset(val timeoutSeconds: Int, val discovery: Boolean, val reading: Boolean) {
    QUICK(15, false, false), FULL(60, true, true)
}

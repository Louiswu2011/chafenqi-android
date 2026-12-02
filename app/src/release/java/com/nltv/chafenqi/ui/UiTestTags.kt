package com.nltv.chafenqi.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// Leave the tag expression unevaluated so its literal is omitted from release bytecode.
@Suppress("UNUSED_PARAMETER")
internal inline fun Modifier.debugTestTag(tag: () -> String): Modifier = this

@Composable
internal inline fun UiTestResourceIds(content: @Composable () -> Unit) {
    content()
}

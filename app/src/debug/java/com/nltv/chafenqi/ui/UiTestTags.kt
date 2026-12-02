package com.nltv.chafenqi.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId

internal inline fun Modifier.debugTestTag(tag: () -> String): Modifier = testTag(tag())

@Composable
internal fun UiTestResourceIds(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        propagateMinConstraints = true
    ) {
        content()
    }
}

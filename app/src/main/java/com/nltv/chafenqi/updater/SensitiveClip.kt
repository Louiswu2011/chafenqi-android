package com.nltv.chafenqi.updater

import android.content.ClipData
import android.os.PersistableBundle

// Same value as ClipDescription.EXTRA_IS_SENSITIVE (API 33); minSdk is lower so use the string.
const val EXTRA_IS_SENSITIVE_KEY = "android.content.extra.IS_SENSITIVE"

fun sensitiveClipData(label: String, text: String): ClipData =
    ClipData.newPlainText(label, text).apply {
        description.extras = PersistableBundle().apply {
            putBoolean(EXTRA_IS_SENSITIVE_KEY, true)
        }
    }

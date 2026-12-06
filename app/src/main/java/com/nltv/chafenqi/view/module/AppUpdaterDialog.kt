package com.nltv.chafenqi.view.module

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nltv.chafenqi.SCREEN_PADDING

@Composable
fun AppUpdaterDialog(snackbarHostState: SnackbarHostState) {
    val model: AppUpdaterViewModel = viewModel()
    val context = LocalContext.current.applicationContext
    val downloadState by model.downloadState.collectAsStateWithLifecycle()

    when (val state = downloadState) {
        AppDownloadState.Idle -> {
            if (model.showConfirmDialog) {
                AppUpdaterInfoDialog(
                    currentVersionCode = model.currentVersionCode,
                    currentBuildNumber = model.currentBuildNumber,
                    latestVersionCode = model.latestVersionCode,
                    latestBuildNumber = model.latestBuildNumber,
                    onConfirm = { model.startUpdate(context) },
                    onDismiss = model::dismissConfirmation
                )
            }
        }

        is AppDownloadState.Downloading -> {
            AppUpdaterDownloadDialog(progress = state.progress)
        }

        is AppDownloadState.Failed -> {
            LaunchedEffect(state, snackbarHostState, model) {
                Log.e("AppUpdater", "Failed to download or install APK", state.error)
                snackbarHostState.showSnackbar("下载更新时出错，请稍后再试")
                model.dismissDownloadFailure()
            }
        }
    }
}

@Composable
private fun AppUpdaterInfoDialog(
    currentVersionCode: String,
    currentBuildNumber: Int,
    latestVersionCode: String,
    latestBuildNumber: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(text = "更新")
            }
        },
        dismissButton = {
            Button(onClick = onDismiss) {
                Text(text = "忽略")
            }
        },
        icon = { Icon(imageVector = Icons.Default.Update, contentDescription = null) },
        title = { Text(text = "发现新版本") },
        text = {
            Text(
                text = "当前版本为：${currentVersionCode} (${currentBuildNumber})" +
                        "\n最新版本为：${latestVersionCode} (${latestBuildNumber})" +
                        "\n是否更新？"
            )
        }
    )
}

@Composable
private fun AppUpdaterDownloadDialog(progress: Float?) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.background(
                MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(15.dp)
            )
        ) {
            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(SCREEN_PADDING * 2)
            ) {
                if (progress == null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.padding(top = SCREEN_PADDING))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "下载中")
                    if (progress != null) {
                        Text(text = "${String.format("%.2f", progress * 100)}%")
                    }
                }
            }
        }
    }
}

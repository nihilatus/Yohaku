package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ink.InkLanguage
import com.example.ink.ModelDownloadState
import com.example.ui.theme.LocalEInkColors

@Composable
fun ModelDownloadDialog(
    language: InkLanguage,
    modelState: ModelDownloadState,
    onDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    val eInk = LocalEInkColors.current

    LaunchedEffect(modelState) {
        if (modelState is ModelDownloadState.Ready) {
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
        title = {
            Text(
                text = stringResource(R.string.dialog_model_title, language.fullLabel),
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            when (modelState) {
                ModelDownloadState.Checking -> {
                    DialogProgressContent(
                        message = stringResource(R.string.dialog_model_checking)
                    )
                }

                ModelDownloadState.Downloading -> {
                    DialogProgressContent(
                        message = stringResource(R.string.dialog_model_downloading, language.shortLabel)
                    )
                }

                ModelDownloadState.NotDownloaded -> {
                    Text(
                        text = stringResource(R.string.dialog_model_not_downloaded, language.shortLabel),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                is ModelDownloadState.Error -> {
                    Text(
                        text = modelState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = eInk.vermilion
                    )
                }

                ModelDownloadState.Ready -> Unit
            }
        },
        confirmButton = {
            when (modelState) {
                ModelDownloadState.NotDownloaded, is ModelDownloadState.Error -> {
                    Button(
                        onClick = onDownload,
                        modifier = Modifier.testTag("dialog_download_model_button")
                    ) {
                        Text(
                            text = if (modelState is ModelDownloadState.Error) {
                                stringResource(R.string.action_retry_download)
                            } else {
                                stringResource(R.string.action_download_model)
                            }
                        )
                    }
                }

                ModelDownloadState.Downloading -> {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.action_download_background))
                    }
                }

                else -> Unit
            }
        },
        dismissButton = {
            if (modelState !is ModelDownloadState.Downloading) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_later))
                }
            }
        }
    )
}

@Composable
private fun DialogProgressContent(message: String) {
    val eInk = LocalEInkColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
            color = eInk.vermilion
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

package com.xypher.crashtimeline.ui

import androidx.compose.runtime.Composable

/**
 * Google Play flavor stub: intentionally excludes Crash Lab triggers to comply
 * with Play Store policies.
 */
@Composable
fun CrashLabTopBarAction(onClick: () -> Unit) = Unit

@Composable
fun CrashLabHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
) = Unit

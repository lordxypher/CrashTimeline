package com.example.myapplication.ui

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import com.example.myapplication.R
import com.example.myapplication.crashlab.CrashLabBottomSheet

@Composable
fun CrashLabTopBarAction(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            painter = painterResource(R.drawable.ic_science),
            contentDescription = "Open Crash Lab",
        )
    }
}

@Composable
fun CrashLabHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
) {
    if (visible) {
        CrashLabBottomSheet(
            onDismiss = onDismiss,
            onCopyText = onCopyText,
        )
    }
}

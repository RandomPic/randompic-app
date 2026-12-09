package com.randompic.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.randompic.android.R
import com.randompic.transport.PendingConnection

/**
 * Both phones show the same [PendingConnection.authenticationDigits]. Comparing them is what stops
 * an unknown phone nearby from joining the session and receiving everyone's photos.
 */
@Composable
fun ConnectionConfirmDialog(
    pending: PendingConnection,
    onAccept: () -> Unit,
    onReject: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onReject,
        containerColor = colors.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        title = {
            Text(
                text = stringResource(R.string.confirm_connection_title, pending.endpointName),
                color = colors.onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = pending.authenticationDigits,
                    style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 8.sp),
                    color = colors.secondary,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                Text(
                    text = stringResource(R.string.confirm_connection_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onAccept) { Text(stringResource(R.string.accept), color = colors.secondary) }
        },
        dismissButton = {
            TextButton(onClick = onReject) { Text(stringResource(R.string.decline), color = colors.onSurfaceVariant) }
        }
    )
}

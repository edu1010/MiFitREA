package dev.mifitrea.ui.scale

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R

/**
 * H02, H16 and H20 states that only the scale can fill: data waiting to be assigned and the
 * independent Mesh gateway. Both are pending. Nothing is collected, assigned or sent from here.
 */
@Composable
internal fun ParityScaleExtras() {
    ScaleCard(stringResource(R.string.parity_scale_pending_title), Modifier.testTag("parity_scale_pending")) {
        Text(stringResource(R.string.parity_scale_pending_body), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.parity_scale_pending_count), style = MaterialTheme.typography.titleSmall)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("parity_scale_collect")) {
                Text(stringResource(R.string.parity_scale_collect))
            }
            Text(stringResource(R.string.parity_scale_collect_reason), style = MaterialTheme.typography.bodySmall)
        }
    }
    ScaleCard(stringResource(R.string.parity_scale_gateway_title), Modifier.testTag("parity_scale_gateway")) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(stringResource(R.string.parity_scale_gateway_status), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.parity_scale_gateway_body), style = MaterialTheme.typography.bodySmall)
        }
    }
}

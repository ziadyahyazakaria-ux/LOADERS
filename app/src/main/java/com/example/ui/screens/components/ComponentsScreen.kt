package com.example.ui.screens.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.Formatters
import com.example.domain.model.ComponentRecord
import com.example.domain.model.ComponentUpdateStatus
import com.example.domain.model.ComponentUpdateStrategy
import com.example.ui.components.ComponentStatusBadge
import com.example.ui.theme.LoadersTheme

@Composable
fun ComponentsScreen(
  viewModel: ComponentsViewModel,
  onNavigateBack: () -> Unit,
  onShowMessage: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current

  LaunchedEffect(uiState.actionMessage) {
    uiState.actionMessage?.let {
      onShowMessage(it)
      viewModel.consumeMessage()
    }
  }

  ComponentsScreenContent(
    uiState = uiState,
    onNavigateBack = onNavigateBack,
    onCheckAll = viewModel::checkAll,
    onUpdateAllNeeded = viewModel::updateAllNeeded,
    onUpdateComponent = viewModel::updateComponent,
    onRollbackComponent = viewModel::rollbackComponent,
    onOpenUrl = { url ->
      runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
      }
    },
    modifier = modifier,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComponentsScreenContent(
  uiState: ComponentsUiState,
  onNavigateBack: () -> Unit,
  onCheckAll: () -> Unit,
  onUpdateAllNeeded: () -> Unit,
  onUpdateComponent: (String) -> Unit,
  onRollbackComponent: (String) -> Unit,
  onOpenUrl: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  var changelogTarget by remember { mutableStateOf<ComponentRecord?>(null) }

  Column(
    modifier = modifier.fillMaxSize(),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    TopAppBar(
      title = { Text(stringResource(R.string.components_title)) },
      navigationIcon = {
        IconButton(onClick = onNavigateBack) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = null,
          )
        }
      },
      actions = {
        TextButton(
          onClick = onCheckAll,
          enabled = !uiState.isChecking && !uiState.isSyncingAll,
          modifier = Modifier.testTag("check_all_components_button"),
        ) {
          if (uiState.isChecking) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
          } else {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
          }
          Text(stringResource(R.string.components_check_all))
        }
      },
    )

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(
      modifier = Modifier
        .widthIn(max = 720.dp)
        .fillMaxSize(),
      contentPadding = PaddingValues(
        start = 16.dp,
        top = 16.dp,
        end = 16.dp,
        bottom = 16.dp + navBarBottom,
      ),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item {
        val hasNeeded = uiState.neededUpdateCount > 0
        val sizeText = if (uiState.neededDownloadBytes > 0L) {
          Formatters.formatBytes(context, uiState.neededDownloadBytes)
        } else {
          uiState.neededUpdateCount.toString()
        }
        Surface(
          color = if (hasNeeded) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
          } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
          },
          shape = MaterialTheme.shapes.large,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = if (hasNeeded) Icons.Default.CloudDownload else Icons.Default.CheckCircle,
                contentDescription = null,
                tint = if (hasNeeded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
              )
              Text(
                text = if (hasNeeded) {
                  stringResource(R.string.components_needed_summary_title, sizeText)
                } else {
                  stringResource(R.string.components_up_to_date_summary_title)
                },
                style = MaterialTheme.typography.titleSmall,
              )
            }
            Text(
              text = if (hasNeeded) {
                stringResource(R.string.components_needed_summary_body)
              } else {
                stringResource(R.string.components_up_to_date_summary_body)
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (hasNeeded) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
              ) {
                Button(
                  onClick = onUpdateAllNeeded,
                  enabled = !uiState.isSyncingAll && !uiState.isChecking,
                  modifier = Modifier.testTag("update_all_needed_button"),
                ) {
                  if (uiState.isSyncingAll) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                  } else {
                    Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                  }
                  Text(
                    if (uiState.neededDownloadBytes > 0L) {
                      stringResource(
                        R.string.components_update_needed_action,
                        Formatters.formatBytes(context, uiState.neededDownloadBytes),
                      )
                    } else {
                      stringResource(R.string.components_update_needed_no_size)
                    },
                  )
                }
              }
            }
          }
        }
      }

      items(uiState.components, key = { it.componentId }) { component ->
        ElevatedCard(
          modifier = Modifier
            .fillMaxWidth()
            .testTag("component_card_${component.componentId}"),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  imageVector = Icons.Default.Build,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(20.dp),
                )
                Text(
                  text = component.displayName,
                  style = MaterialTheme.typography.titleMedium,
                )
              }
              ComponentStatusBadge(status = component.updateStatus)
            }

            Text(
              text = stringResource(R.string.components_installed_ver, component.installedVersion),
              style = MaterialTheme.typography.bodyMedium,
            )

            component.latestKnownVersion?.let { latest ->
              Text(
                text = stringResource(R.string.components_latest_ver, latest),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }

            val lastChecked = component.lastCheckedAt?.let { Formatters.formatTimestamp(it) }
              ?.takeIf { it.isNotBlank() }
              ?: stringResource(R.string.components_never_checked)
            Text(
              text = stringResource(R.string.components_last_checked, lastChecked),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            component.updateSizeBytes?.takeIf { it > 0L }?.let { bytes ->
              Text(
                text = stringResource(
                  R.string.components_size_label,
                  Formatters.formatBytes(context, bytes),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }

            TextButton(
              onClick = { onOpenUrl(component.sourceRepository) },
              contentPadding = PaddingValues(0.dp),
            ) {
              Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(
                text = stringResource(R.string.components_source_label, component.sourceRepository),
                style = MaterialTheme.typography.labelSmall,
              )
            }

            Text(
              text = if (component.updateStrategy == ComponentUpdateStrategy.APP_RELEASE_BUNDLED) {
                stringResource(R.string.components_bundled_note)
              } else {
                stringResource(R.string.components_runtime_note)
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              if (!component.releaseNotes.isNullOrBlank()) {
                TextButton(onClick = { changelogTarget = component }) {
                  Text(stringResource(R.string.components_changelog))
                }
              }
              if (component.canRollback) {
                OutlinedButton(onClick = { onRollbackComponent(component.componentId) }) {
                  Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text(stringResource(R.string.components_rollback))
                }
              }
              if (component.updateStrategy == ComponentUpdateStrategy.RUNTIME_UPDATABLE &&
                (component.updateStatus == ComponentUpdateStatus.UPDATE_AVAILABLE ||
                  component.updateStatus == ComponentUpdateStatus.FAILED) &&
                !component.downloadAssetUrl.isNullOrBlank()
              ) {
                Button(
                  onClick = { onUpdateComponent(component.componentId) },
                  modifier = Modifier.testTag("update_button_${component.componentId}"),
                ) {
                  Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(4.dp))
                  Text(stringResource(R.string.components_update_action))
                }
              }
            }
          }
        }
      }

      item {
        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
          Text(
            text = stringResource(R.string.components_history_title),
            style = MaterialTheme.typography.titleMedium,
          )
        }
      }

      if (uiState.history.isEmpty()) {
        item {
          Text(
            text = stringResource(R.string.components_no_history),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      } else {
        items(uiState.history, key = { it.id }) { entry ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = if (entry.succeeded) Icons.Default.CheckCircle else Icons.Default.Error,
              contentDescription = null,
              tint = if (entry.succeeded) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
              modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "${entry.componentName}: ${entry.fromVersion} → ${entry.toVersion}",
                style = MaterialTheme.typography.labelLarge,
              )
              Text(
                text = "${entry.message} · ${Formatters.formatTimestamp(entry.timestamp)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }

  changelogTarget?.let { comp ->
    AlertDialog(
      onDismissRequest = { changelogTarget = null },
      title = { Text("${comp.displayName} ${comp.latestKnownVersion.orEmpty()}") },
      text = {
        Column(
          modifier = Modifier
            .heightIn(max = 360.dp)
            .verticalScroll(rememberScrollState()),
        ) {
          Text(
            text = comp.releaseNotes.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
          )
        }
      },
      confirmButton = {
        TextButton(onClick = { changelogTarget = null }) {
          Text(stringResource(R.string.format_close))
        }
      },
    )
  }
}

@Preview(showBackground = true)
@Composable
private fun ComponentsScreenPreview() {
  LoadersTheme {
    ComponentsScreenContent(
      uiState = ComponentsUiState(),
      onNavigateBack = {},
      onCheckAll = {},
      onUpdateAllNeeded = {},
      onUpdateComponent = {},
      onRollbackComponent = {},
      onOpenUrl = {},
    )
  }
}

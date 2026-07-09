// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.view

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tailscale.ipn.App
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.model.SplitTunnelBackup
import com.tailscale.ipn.ui.theme.onWarning
import com.tailscale.ipn.ui.theme.ts_color_light_blue
import com.tailscale.ipn.ui.theme.warning
import com.tailscale.ipn.ui.util.InstalledApp
import com.tailscale.ipn.ui.util.Lists
import com.tailscale.ipn.ui.util.set
import com.tailscale.ipn.ui.viewModel.SplitTunnelAppPickerViewModel
import com.tailscale.ipn.ui.viewModel.SplitTunnelImportPreview

@Composable
fun SplitTunnelAppPickerView(
    backToSettings: BackNavigation,
    model: SplitTunnelAppPickerViewModel = viewModel(),
) {
  val filteredApps by model.filteredApps.collectAsState()
  val selectedPackageNames by model.selectedPackageNames.collectAsState()
  val allowSelected by model.allowSelected.collectAsState()
  val searchTerm by model.searchTerm.collectAsState()
  val showSystemApps by model.showSystemApps.collectAsState()
  val builtInDisallowedPackageNames: List<String> = App.get().builtInDisallowedPackageNames
  val mdmIncludedPackages by model.mdmIncludedPackages.collectAsState()
  val mdmExcludedPackages by model.mdmExcludedPackages.collectAsState()
  val showHeaderMenu by model.showHeaderMenu.collectAsState()
  val showSwitchDialog by model.showSwitchDialog.collectAsState()
  val pendingImport by model.pendingImport.collectAsState()
  val importError by model.importError.collectAsState()

  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current
  // The selection is managed by MDM: hide backup controls since the user's own selection is ignored.
  val managed =
      mdmIncludedPackages.value?.isNotEmpty() == true || mdmExcludedPackages.value?.isNotEmpty() == true

  var showExportChooser by remember { mutableStateOf(false) }
  var showImportChooser by remember { mutableStateOf(false) }
  var showModeInfo by remember { mutableStateOf(false) }

  val exportFileLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
          uri ->
        if (uri != null) {
          val ok = writeTextToUri(context, uri, model.buildBackupJson())
          if (ok) {
            Toast.makeText(context, R.string.split_tunnel_saved, Toast.LENGTH_SHORT).show()
          } else {
            Toast.makeText(context, R.string.split_tunnel_export_failed, Toast.LENGTH_SHORT).show()
          }
        }
      }
  val importFileLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
          model.prepareImport(readTextFromUri(context, uri) ?: "")
        }
      }

  if (showSwitchDialog) {
    SwitchAlertDialog(
        allowSelected = allowSelected,
        onConfirm = {
          model.showSwitchDialog.set(false)
          model.performSelectionSwitch()
        },
        onDismiss = { model.showSwitchDialog.set(false) },
    )
  }

  if (showExportChooser) {
    BackupMethodDialog(
        title = stringResource(R.string.export_method_title),
        options =
            listOf(
                stringResource(R.string.export_to_file) to
                    {
                      showExportChooser = false
                      exportFileLauncher.launch(model.backupFileName())
                    },
                stringResource(R.string.export_share) to
                    {
                      showExportChooser = false
                      shareText(context, model.buildBackupJson())
                    },
                stringResource(R.string.export_copy) to
                    {
                      showExportChooser = false
                      clipboard.setText(AnnotatedString(model.buildBackupJson()))
                      Toast.makeText(context, R.string.split_tunnel_copied, Toast.LENGTH_SHORT)
                          .show()
                    }),
        onDismiss = { showExportChooser = false },
    )
  }

  if (showImportChooser) {
    BackupMethodDialog(
        title = stringResource(R.string.import_method_title),
        options =
            listOf(
                stringResource(R.string.import_from_file) to
                    {
                      showImportChooser = false
                      importFileLauncher.launch(arrayOf("application/json", "text/*"))
                    },
                stringResource(R.string.import_paste) to
                    {
                      showImportChooser = false
                      val text = clipboard.getText()?.text
                      if (text.isNullOrBlank()) {
                        Toast.makeText(
                                context, R.string.split_tunnel_clipboard_empty, Toast.LENGTH_SHORT)
                            .show()
                      } else {
                        model.prepareImport(text)
                      }
                    }),
        onDismiss = { showImportChooser = false },
    )
  }

  pendingImport?.let { preview ->
    ImportConfirmDialog(
        preview = preview,
        onApply = { replace ->
          model.applyImport(replace = replace)
          Toast.makeText(
                  context,
                  context.getString(R.string.split_tunnel_imported, preview.totalCount),
                  Toast.LENGTH_SHORT)
              .show()
        },
        onDismiss = { model.dismissImport() },
    )
  }

  importError?.let { err ->
    val message =
        when (err) {
          SplitTunnelBackup.ParseError.NEWER_VERSION ->
              stringResource(R.string.import_error_newer_version)
          SplitTunnelBackup.ParseError.NOT_A_BACKUP ->
              stringResource(R.string.import_error_not_a_backup)
        }
    AlertDialog(
        onDismissRequest = { model.dismissImportError() },
        title = { Text(stringResource(R.string.import_failed_title)) },
        text = { Text(message) },
        confirmButton = {
          TextButton(onClick = { model.dismissImportError() }) {
            Text(stringResource(R.string.ok))
          }
        },
    )
  }

  if (showModeInfo) {
    ModeInfoDialog(allowSelected = allowSelected, onDismiss = { showModeInfo = false })
  }

  Scaffold(
      topBar = {
        Header(
            titleRes = R.string.split_tunneling,
            onBack = backToSettings,
            actions = {
              Row {
                FusMenu(
                    viewModel = model,
                    showBackupItems = !managed,
                    onSwitchClick = { model.showSwitchDialog.set(true) },
                    onExportClick = { showExportChooser = true },
                    onImportClick = { showImportChooser = true },
                )
                IconButton(onClick = { model.showHeaderMenu.set(!showHeaderMenu) }) {
                  Icon(Icons.Default.MoreVert, "menu")
                }
              }
            },
        )
      },
  ) { innerPadding ->
    // When the split tunneling app set is managed by MDM, the picker is read-only: show only the
    // relevant notice and no interactive controls.
    when {
      mdmExcludedPackages.value?.isNotEmpty() == true -> {
        Box(modifier = Modifier.padding(innerPadding)) {
          ListItem(
              headlineContent = {
                Text(stringResource(R.string.certain_apps_are_not_routed_via_tailscale))
              })
        }
      }
      mdmIncludedPackages.value?.isNotEmpty() == true -> {
        Box(modifier = Modifier.padding(innerPadding)) {
          ListItem(
              headlineContent = {
                Text(stringResource(R.string.only_specific_apps_are_routed_via_tailscale))
              })
        }
      }
      else -> {
        Column(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
          // A compact one-line mode indicator. The full mode description — and, in include mode, the
          // Google Play Services dependency note — live behind the info icon so they don't eat the
          // vertical space the search field and app list need.
          ModeBanner(allowSelected = allowSelected, onInfoClick = { showModeInfo = true })
          AppSearchField(
              searchTerm = searchTerm,
              onValueChange = model::updateSearchTerm,
              onClear = { model.updateSearchTerm("") },
          )
          SelectionToolbar(
              selectedCount = selectedPackageNames.size,
              showSystemApps = showSystemApps,
              onSelectAll = { model.selectAllVisible() },
              onDeselectAll = { model.deselectAllVisible() },
              onToggleSystemApps = { model.toggleShowSystemApps() },
          )
          AppList(
              model = model,
              filteredApps = filteredApps,
              searchTerm = searchTerm,
              allowSelected = allowSelected,
              selectedPackageNames = selectedPackageNames,
              builtInDisallowedPackageNames = builtInDisallowedPackageNames,
          )
        }
      }
    }
  }
}

/**
 * A compact one-line colored bar making the active mode unmistakable. Excluding uses a warning
 * color, including uses the Tailscale blue, so the two never look alike and the user is less likely
 * to misread which way a checkbox applies after switching modes. The longer explanation is behind
 * the trailing info icon ([onInfoClick]) to keep the search field and list front and center.
 */
@Composable
private fun ModeBanner(allowSelected: Boolean, onInfoClick: () -> Unit) {
  val container = if (allowSelected) ts_color_light_blue else MaterialTheme.colorScheme.warning
  val onContainer = if (allowSelected) Color.White else MaterialTheme.colorScheme.onWarning
  val title =
      stringResource(
          if (allowSelected) R.string.included_mode_banner_title
          else R.string.excluded_mode_banner_title)

  Row(
      modifier =
          Modifier.fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 6.dp)
              .background(container, RoundedCornerShape(10.dp))
              .padding(start = 14.dp, end = 4.dp),
      verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            color = onContainer,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onInfoClick) {
          Icon(
              Icons.Outlined.Info,
              contentDescription = stringResource(R.string.split_tunnel_mode_info),
              tint = onContainer,
          )
        }
      }
}

/**
 * The detail behind the mode bar's info icon: what the current mode does and, in include mode, the
 * reminder that Google apps also need Google Play Services included. Shown on demand so it doesn't
 * permanently consume the space the app list needs.
 */
@Composable
private fun ModeInfoDialog(allowSelected: Boolean, onDismiss: () -> Unit) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = {
        Text(
            stringResource(
                if (allowSelected) R.string.included_mode_banner_title
                else R.string.excluded_mode_banner_title))
      },
      text = {
        Column {
          Text(
              stringResource(
                  if (allowSelected) R.string.selected_apps_will_access_tailscale
                  else
                      R.string
                          .selected_apps_will_access_the_internet_directly_without_using_tailscale))
          if (allowSelected) {
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.google_apps_dependency_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      },
      confirmButton = {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) }
      },
  )
}

@Composable
private fun AppSearchField(
    searchTerm: String,
    onValueChange: (String) -> Unit,
    onClear: () -> Unit,
) {
  val searchLabel = stringResource(R.string.search_apps)
  OutlinedTextField(
      value = searchTerm,
      onValueChange = onValueChange,
      singleLine = true,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
      // The label provides the accessible name; avoid clearAndSetSemantics here so the text field
      // keeps its editable/input semantics for TalkBack.
      label = { Text(searchLabel) },
      placeholder = { Text(stringResource(R.string.search_apps_hint)) },
      leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
      trailingIcon = {
        if (searchTerm.isNotEmpty()) {
          IconButton(onClick = onClear) {
            Icon(
                Icons.Default.Clear,
                contentDescription = stringResource(R.string.clear_search_apps))
          }
        }
      },
  )
}

@Composable
private fun SelectionToolbar(
    selectedCount: Int,
    showSystemApps: Boolean,
    onSelectAll: () -> Unit,
    onDeselectAll: () -> Unit,
    onToggleSystemApps: () -> Unit,
) {
  Row(
      modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
      verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.count_selected_apps, selectedCount),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f))
        TextButton(onClick = onSelectAll) { Text(stringResource(R.string.select_all)) }
        TextButton(onClick = onDeselectAll) { Text(stringResource(R.string.deselect_all)) }
      }
  Row(
      modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.show_system_apps),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f))
        Switch(checked = showSystemApps, onCheckedChange = { onToggleSystemApps() })
      }
}

@Composable
private fun AppList(
    model: SplitTunnelAppPickerViewModel,
    filteredApps: com.tailscale.ipn.ui.viewModel.SplitTunnelAppList,
    searchTerm: String,
    allowSelected: Boolean,
    selectedPackageNames: List<String>,
    builtInDisallowedPackageNames: List<String>,
) {
  LazyColumn(modifier = Modifier.fillMaxSize()) {
    when {
      filteredApps.loading -> {
        item("spinner") {
          Box(
              modifier = Modifier.fillMaxWidth().padding(32.dp),
              contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator(
                modifier = Modifier.width(64.dp),
                color = MaterialTheme.colorScheme.secondary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
          }
        }
      }
      filteredApps.totalVisible == 0 -> {
        item("emptyState") {
          Box(
              modifier = Modifier.fillMaxWidth().padding(24.dp),
              contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.no_apps_match_search, searchTerm),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
        }
      }
      else -> {
        if (filteredApps.selected.isNotEmpty()) {
          item("selectedHeader") {
            Lists.SectionDivider(
                stringResource(
                    if (allowSelected) R.string.included_section_title
                    else R.string.excluded_section_title,
                    filteredApps.selected.size))
          }
          // Same key (packageName) is used in both groups so that toggling an app animates it
          // moving between "selected" and "all apps" instead of fading in a new item.
          items(filteredApps.selected, key = { it.packageName }) { app ->
            AppRow(
                model = model,
                app = app,
                checked = true,
                enabled = !builtInDisallowedPackageNames.contains(app.packageName),
                alwaysExcluded = builtInDisallowedPackageNames.contains(app.packageName),
                modifier = Modifier.animateItem(),
            )
          }
        }

        if (filteredApps.unselected.isNotEmpty()) {
          item("allAppsHeader") {
            Lists.SectionDivider(stringResource(R.string.all_apps_section_title))
          }
          items(filteredApps.unselected, key = { it.packageName }) { app ->
            AppRow(
                model = model,
                app = app,
                checked = selectedPackageNames.contains(app.packageName),
                enabled = !builtInDisallowedPackageNames.contains(app.packageName),
                alwaysExcluded = builtInDisallowedPackageNames.contains(app.packageName),
                modifier = Modifier.animateItem(),
            )
          }
        }

        item("reconnectNote") {
          Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                stringResource(R.string.changes_apply_on_reconnect),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun AppRow(
    model: SplitTunnelAppPickerViewModel,
    app: InstalledApp,
    checked: Boolean,
    enabled: Boolean,
    // True for apps Tailscale always keeps out of the tunnel (see builtInDisallowedPackageNames).
    // Their checkbox is locked, so we explain why right under the package name.
    alwaysExcluded: Boolean,
    modifier: Modifier = Modifier,
) {
  // Icons are relatively expensive to load, so cache per package for the lifetime of this row.
  val icon: ImageBitmap? =
      remember(app.packageName) {
        try {
          model.installedAppsManager.packageManager
              .getApplicationIcon(app.packageName)
              .toBitmap()
              .asImageBitmap()
        } catch (e: Exception) {
          null
        }
      }
  val toggleDescription = stringResource(R.string.app_checkbox_content_description, app.name)

  Column(modifier = modifier) {
    ListItem(
        headlineContent = { Text(app.name, fontWeight = FontWeight.SemiBold) },
        leadingContent = {
          if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                modifier = Modifier.width(40.dp).height(40.dp),
            )
          } else {
            Box(modifier = Modifier.width(40.dp).height(40.dp))
          }
        },
        supportingContent = {
          Column {
            Text(
                app.packageName,
                color = MaterialTheme.colorScheme.secondary,
                fontSize = MaterialTheme.typography.bodySmall.fontSize,
                letterSpacing = MaterialTheme.typography.bodySmall.letterSpacing,
            )
            if (alwaysExcluded) {
              Text(
                  stringResource(R.string.built_in_excluded_note),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  style = MaterialTheme.typography.bodySmall,
              )
            }
          }
        },
        trailingContent = {
          Checkbox(
              checked = checked,
              enabled = enabled,
              onCheckedChange = { isChecked ->
                if (isChecked) {
                  model.select(packageName = app.packageName)
                } else {
                  model.deselect(packageName = app.packageName)
                }
              },
              // Merge (not clear) so the checkbox keeps its toggleable semantics for TalkBack.
              modifier = Modifier.semantics { contentDescription = toggleDescription },
          )
        },
    )
    Lists.ItemDivider()
  }
}

@Composable
fun FusMenu(
    viewModel: SplitTunnelAppPickerViewModel,
    showBackupItems: Boolean,
    onSwitchClick: (() -> Unit),
    onExportClick: (() -> Unit),
    onImportClick: (() -> Unit),
) {
  val expanded by viewModel.showHeaderMenu.collectAsState()
  val allowSelected by viewModel.allowSelected.collectAsState()

  DropdownMenu(
      expanded = expanded,
      onDismissRequest = { viewModel.showHeaderMenu.set(false) },
      modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainer),
  ) {
    MenuItem(
        onClick = {
          viewModel.showHeaderMenu.set(false)
          onSwitchClick()
        },
        text =
            stringResource(
                if (allowSelected) R.string.switch_to_select_to_exclude
                else R.string.switch_to_select_to_include),
    )
    if (showBackupItems) {
      MenuItem(
          onClick = {
            viewModel.showHeaderMenu.set(false)
            onExportClick()
          },
          text = stringResource(R.string.export_selection),
      )
      MenuItem(
          onClick = {
            viewModel.showHeaderMenu.set(false)
            onImportClick()
          },
          text = stringResource(R.string.import_selection),
      )
    }
  }
}

/**
 * A small dialog listing the ways to export or import (save to file / share / copy, or open file /
 * paste). Each entry is a full-width clickable row; the caller supplies the label + action.
 */
@Composable
private fun BackupMethodDialog(
    title: String,
    options: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit,
) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text(title) },
      text = {
        Column {
          options.forEach { (label, action) ->
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.fillMaxWidth().clickable(onClick = action).padding(vertical = 14.dp),
            )
          }
        }
      },
      confirmButton = {},
      dismissButton = {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
      },
  )
}

/**
 * Confirms an import, spelling out the backup's mode, how many apps it holds, how many aren't
 * installed yet, and what the user currently has. Offers Replace always and Merge only when the
 * backup's mode matches the current one (see [SplitTunnelImportPreview.canMerge]).
 */
@Composable
private fun ImportConfirmDialog(
    preview: SplitTunnelImportPreview,
    onApply: (replace: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
  val modeText =
      stringResource(
          if (preview.backup.allowSelected) R.string.import_mode_include
          else R.string.import_mode_exclude)
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text(stringResource(R.string.import_confirm_title)) },
      text = {
        Column {
          Text(
              stringResource(
                  R.string.import_confirm_body,
                  preview.totalCount,
                  modeText,
                  preview.currentCount))
          if (preview.notInstalledCount > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.import_not_installed_note, preview.notInstalledCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      },
      confirmButton = {
        Row {
          if (preview.canMerge) {
            TextButton(
                onClick = {
                  onApply(false)
                  onDismiss()
                }) {
                  Text(stringResource(R.string.import_merge))
                }
          }
          TextButton(
              onClick = {
                onApply(true)
                onDismiss()
              }) {
                Text(stringResource(R.string.import_replace))
              }
        }
      },
      dismissButton = {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
      },
  )
}

private fun writeTextToUri(context: Context, uri: Uri, text: String): Boolean =
    try {
      context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
      true
    } catch (e: Exception) {
      false
    }

// Reads the picked document, capped so an accidentally-chosen huge file can't exhaust memory. A
// backup is tiny; anything beyond the cap is treated as unreadable and fails import validation.
private fun readTextFromUri(context: Context, uri: Uri, cap: Int = 1_000_000): String? =
    try {
      context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
        val buf = CharArray(cap)
        val n = reader.read(buf, 0, cap)
        if (n <= 0) "" else String(buf, 0, n)
      }
    } catch (e: Exception) {
      null
    }

private fun shareText(context: Context, text: String) {
  val send =
      Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
      }
  context.startActivity(Intent.createChooser(send, null))
}

@Composable
fun SwitchAlertDialog(allowSelected: Boolean, onConfirm: (() -> Unit), onDismiss: (() -> Unit)) {
  val switchString =
      stringResource(
          if (allowSelected) R.string.switch_to_select_to_exclude
          else R.string.switch_to_select_to_include)
  val switchDescription =
      stringResource(
          if (allowSelected)
              R.string.selected_apps_will_access_the_internet_directly_without_using_tailscale
          else R.string.selected_apps_will_access_tailscale)

  AlertDialog(
      title = { Text(text = "$switchString?") },
      text = {
        Text(
            text =
                stringResource(R.string.your_current_selection_will_be_cleared) +
                    "\n$switchDescription")
      },
      onDismissRequest = onDismiss,
      confirmButton = { TextButton(onClick = onConfirm) { Text(text = switchString) } },
      dismissButton = {
        TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.cancel)) }
      },
  )
}

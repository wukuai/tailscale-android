// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.view

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tailscale.ipn.App
import com.tailscale.ipn.R
import com.tailscale.ipn.ui.theme.onWarning
import com.tailscale.ipn.ui.theme.ts_color_light_blue
import com.tailscale.ipn.ui.theme.warning
import com.tailscale.ipn.ui.util.InstalledApp
import com.tailscale.ipn.ui.util.Lists
import com.tailscale.ipn.ui.util.set
import com.tailscale.ipn.ui.viewModel.SplitTunnelAppPickerViewModel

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

  Scaffold(
      topBar = {
        Header(
            titleRes = R.string.split_tunneling,
            onBack = backToSettings,
            actions = {
              Row {
                FusMenu(viewModel = model, onSwitchClick = { model.showSwitchDialog.set(true) })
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
          ModeBanner(allowSelected = allowSelected)
          // Including an app routes ALL of its traffic through Tailscale and nothing else. Google
          // apps delegate networking to Google Play Services (a separate package/UID), so including
          // e.g. YouTube without it leaves that traffic outside the tunnel and the app fails to
          // connect. Only relevant when including apps; excluding has no such dependency.
          if (allowSelected) {
            DependencyHint()
          }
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
 * A colored strip at the top of the picker making the active mode unmistakable. Excluding uses a
 * warning color, including uses the Tailscale blue, so the two never look alike and the user is
 * less likely to misread which way a checkbox applies after switching modes.
 */
@Composable
private fun ModeBanner(allowSelected: Boolean) {
  val container = if (allowSelected) ts_color_light_blue else MaterialTheme.colorScheme.warning
  val onContainer = if (allowSelected) Color.White else MaterialTheme.colorScheme.onWarning
  val title =
      stringResource(
          if (allowSelected) R.string.included_mode_banner_title
          else R.string.excluded_mode_banner_title)
  val description =
      stringResource(
          if (allowSelected) R.string.selected_apps_will_access_tailscale
          else R.string.selected_apps_will_access_the_internet_directly_without_using_tailscale)

  Box(
      modifier =
          Modifier.fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 8.dp)
              .background(container, RoundedCornerShape(12.dp))
              .padding(horizontal = 16.dp, vertical = 12.dp)) {
        Column {
          Text(
              title,
              color = onContainer,
              fontWeight = FontWeight.SemiBold,
              style = MaterialTheme.typography.titleSmall)
          Spacer(Modifier.height(2.dp))
          Text(description, color = onContainer, style = MaterialTheme.typography.bodySmall)
        }
      }
}

/**
 * An informational note shown in "include" mode reminding the user that Google apps depend on
 * Google Play Services, which must be included alongside them. Kept visually quiet (no container
 * color) so it reads as guidance rather than a warning.
 */
@Composable
private fun DependencyHint() {
  Text(
      stringResource(R.string.google_apps_dependency_hint),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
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
          Text(
              app.packageName,
              color = MaterialTheme.colorScheme.secondary,
              fontSize = MaterialTheme.typography.bodySmall.fontSize,
              letterSpacing = MaterialTheme.typography.bodySmall.letterSpacing,
          )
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
fun FusMenu(viewModel: SplitTunnelAppPickerViewModel, onSwitchClick: (() -> Unit)) {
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
  }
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

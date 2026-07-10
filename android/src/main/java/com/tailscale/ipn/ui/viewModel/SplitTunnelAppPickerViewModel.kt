// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.viewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tailscale.ipn.App
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.mdm.SettingState
import com.tailscale.ipn.ui.model.SplitTunnelBackup
import com.tailscale.ipn.ui.model.SplitTunnelMode
import com.tailscale.ipn.ui.util.InstalledApp
import com.tailscale.ipn.ui.util.InstalledAppsManager
import com.tailscale.ipn.ui.util.set
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The apps to display in the picker, already filtered by the current search term / system-app
 * visibility and split into a "selected" group (pinned to the top) and the remaining apps.
 *
 * [totalVisible] is the number of apps matching the current filter regardless of the
 * selected/unselected split, so the view can distinguish "no apps match the search" from "search
 * matched apps that are all already selected".
 */
data class SplitTunnelAppList(
    val selected: List<InstalledApp> = emptyList(),
    val unselected: List<InstalledApp> = emptyList(),
    val totalVisible: Int = 0,
    val loading: Boolean = true,
)

/**
 * A validated backup that the user is about to import, together with the counts the confirmation
 * dialog needs to explain what will happen.
 *
 * [notInstalledCount] apps are kept but only take effect once installed. [canMerge] is true only
 * when the backup's mode matches the current mode; merging across modes is disallowed because the
 * same package would flip meaning (included vs excluded).
 */
data class SplitTunnelImportPreview(
    val backup: SplitTunnelBackup,
    val totalCount: Int,
    val notInstalledCount: Int,
    val currentCount: Int,
    val canMerge: Boolean,
)

class SplitTunnelAppPickerViewModel : ViewModel() {
  val installedAppsManager = InstalledAppsManager(packageManager = App.get().packageManager)

  val installedApps: StateFlow<List<InstalledApp>> =
      flow {
            emit(installedAppsManager.fetchInstalledApps())
            initSelectedPackageNames()
          }
          .flowOn(Dispatchers.IO)
          .stateIn(
              scope = viewModelScope,
              started = SharingStarted.WhileSubscribed(5000),
              initialValue = listOf(),
          )
  // The apps shown/checked for the *current* mode: the include list in Include mode, the exclude
  // list (plus built-in disallowed) in Exclude mode, empty in Global.
  val selectedPackageNames: StateFlow<List<String>> = MutableStateFlow(listOf())

  val mode: StateFlow<SplitTunnelMode> = MutableStateFlow(App.get().splitTunnelMode())
  val showHeaderMenu: StateFlow<Boolean> = MutableStateFlow(false)

  // Packages that are part of the stored selection but not installed on this device (typically
  // restored from a backup before the app was reinstalled). They are kept and re-saved so editing
  // the list never drops them, but they are not shown in the picker (there is no app to show).
  val notInstalledSelected: StateFlow<Set<String>> = MutableStateFlow(emptySet())

  // A validated backup awaiting the user's replace/merge choice; non-null shows the confirm dialog.
  val pendingImport: StateFlow<SplitTunnelImportPreview?> = MutableStateFlow(null)
  // Set when an import failed validation; non-null shows an error dialog.
  val importError: StateFlow<SplitTunnelBackup.ParseError?> = MutableStateFlow(null)

  // The raw search term as typed by the user. [filteredApps] debounces this before filtering.
  val searchTerm: StateFlow<String> = MutableStateFlow("")
  // Whether to include system apps in the list. Defaults to false: system apps are typically
  // numerous and rarely need per-app control, so they stay collapsed until the user opts in.
  val showSystemApps: StateFlow<Boolean> = MutableStateFlow(false)

  val mdmExcludedPackages: StateFlow<SettingState<String?>> = MDMSettings.excludedPackages.flow
  val mdmIncludedPackages: StateFlow<SettingState<String?>> = MDMSettings.includedPackages.flow

  private var saveJob: Job? = null

  /**
   * The filtered, grouped list shown by the picker. Recomputed off the main thread whenever the
   * installed apps, the current selection, the (debounced) search term, or the system-app toggle
   * change. Search and grouping happen here rather than during composition so the list does not do
   * a full recompute on every recomposition.
   */
  @OptIn(FlowPreview::class)
  val filteredApps: StateFlow<SplitTunnelAppList> =
      combine(
              installedApps,
              selectedPackageNames,
              searchTerm.debounce(200),
              showSystemApps,
          ) { apps, selected, query, showSystem ->
            if (apps.isEmpty()) {
              return@combine SplitTunnelAppList(loading = true)
            }
            val selectedSet = selected.toSet()
            val trimmedQuery = query.trim()
            val matches =
                apps.filter { app ->
                  // Keep a selected system app visible even while system apps are collapsed, so the
                  // user never loses sight of something they have already chosen.
                  val visibleByType =
                      showSystem || !app.isSystem || selectedSet.contains(app.packageName)
                  visibleByType && app.matches(trimmedQuery)
                }
            SplitTunnelAppList(
                selected = matches.filter { selectedSet.contains(it.packageName) },
                unselected = matches.filterNot { selectedSet.contains(it.packageName) },
                totalVisible = matches.size,
                loading = false,
            )
          }
          .flowOn(Dispatchers.Default)
          .stateIn(
              scope = viewModelScope,
              started = SharingStarted.WhileSubscribed(5000),
              initialValue = SplitTunnelAppList(loading = true),
          )

  private fun InstalledApp.matches(query: String): Boolean {
    if (query.isEmpty()) return true
    return name.contains(query, ignoreCase = true) || packageName.contains(query, ignoreCase = true)
  }

  private fun initSelectedPackageNames() {
    val m = App.get().splitTunnelMode()
    mode.set(m)
    val installed = installedApps.value.map { it.packageName }.toSet()
    when (m) {
      SplitTunnelMode.INCLUDE -> {
        val stored = App.get().includedPackageNames().toSet()
        // Remember stored packages that aren't installed here so a later edit doesn't drop them.
        notInstalledSelected.set(stored - installed)
        selectedPackageNames.set(stored.intersect(installed).toList())
      }
      SplitTunnelMode.EXCLUDE -> {
        val stored = App.get().excludedPackageNames().toSet()
        notInstalledSelected.set(stored - installed)
        selectedPackageNames.set(
            stored.union(App.get().builtInDisallowedPackageNames).intersect(installed).toList())
      }
      SplitTunnelMode.GLOBAL -> {
        notInstalledSelected.set(emptySet())
        selectedPackageNames.set(emptyList())
      }
    }
  }

  /** Switches mode without discarding either list, then reloads the new mode's selection. */
  fun setMode(newMode: SplitTunnelMode) {
    if (newMode == mode.value) return
    App.get().setSplitTunnelMode(newMode)
    initSelectedPackageNames()
  }

  fun updateSearchTerm(term: String) {
    searchTerm.set(term)
  }

  fun toggleShowSystemApps() {
    showSystemApps.set(!showSystemApps.value)
  }

  fun select(packageName: String) {
    if (selectedPackageNames.value.contains(packageName)) return

    selectedPackageNames.set(selectedPackageNames.value + packageName)
    debounceSave()
  }

  fun deselect(packageName: String) {
    selectedPackageNames.set(selectedPackageNames.value - packageName)
    debounceSave()
  }

  /**
   * Selects every app currently matching the filter, except those the user is not allowed to toggle
   * (the built-in disallowed packages, whose checkboxes are disabled).
   */
  fun selectAllVisible() {
    val disallowed = App.get().builtInDisallowedPackageNames.toSet()
    val current = filteredApps.value
    val toAdd =
        (current.selected + current.unselected)
            .map { it.packageName }
            .filterNot { disallowed.contains(it) }
    val merged = (selectedPackageNames.value + toAdd).distinct()
    if (merged.size == selectedPackageNames.value.size) return
    selectedPackageNames.set(merged)
    debounceSave()
  }

  /** Deselects every app currently matching the filter. */
  fun deselectAllVisible() {
    val visible =
        (filteredApps.value.selected + filteredApps.value.unselected).map { it.packageName }.toSet()
    if (visible.isEmpty()) return
    val remaining = selectedPackageNames.value.filterNot { visible.contains(it) }
    if (remaining.size == selectedPackageNames.value.size) return
    selectedPackageNames.set(remaining)
    debounceSave()
  }

  private fun debounceSave() {
    saveJob?.cancel()
    saveJob =
        viewModelScope.launch {
          delay(500) // Wait to batch multiple rapid updates
          // Union with not-installed packages so edits never drop entries restored from a backup
          // for apps that aren't installed yet. Saves to the current mode's list.
          val all = (selectedPackageNames.value + notInstalledSelected.value).distinct()
          when (mode.value) {
            SplitTunnelMode.INCLUDE -> App.get().updateIncludedPackages(all)
            SplitTunnelMode.EXCLUDE -> App.get().updateExcludedPackages(all)
            SplitTunnelMode.GLOBAL -> {} // Global has no per-app list.
          }
        }
  }

  /**
   * Serializes the current selection (mode + chosen packages, with human-readable labels) to a
   * backup JSON string. Built-in disallowed packages are omitted: they are applied automatically on
   * every device, so there is no need to carry them in the backup.
   */
  fun buildBackupJson(): String {
    val labelByPkg = installedApps.value.associate { it.packageName to it.name }
    val builtIn = App.get().builtInDisallowedPackageNames.toSet()
    val packages =
        (selectedPackageNames.value + notInstalledSelected.value)
            .distinct()
            .filterNot { builtIn.contains(it) }
            .map { it to (labelByPkg[it] ?: "") }
    return SplitTunnelBackup.encode(mode.value, packages)
  }

  /** Suggested file name for an exported backup, e.g. `tailscale-split-tunnel-2026-07-10.json`. */
  fun backupFileName(): String {
    val date = java.time.LocalDate.now().toString()
    return "tailscale-split-tunnel-$date.json"
  }

  /**
   * Validates [text] as a backup and, on success, stages it in [pendingImport] for the user to
   * confirm; on failure sets [importError]. Called from both the file picker and clipboard paste.
   */
  fun prepareImport(text: String) {
    SplitTunnelBackup.decode(text)
        .onSuccess { backup ->
          val installed = installedApps.value.map { it.packageName }.toSet()
          val pkgs = backup.apps.map { it.pkg }.filter { it.isNotEmpty() }.distinct()
          val current = (selectedPackageNames.value + notInstalledSelected.value).distinct().size
          pendingImport.set(
              SplitTunnelImportPreview(
                  backup = backup,
                  totalCount = pkgs.size,
                  notInstalledCount = pkgs.count { !installed.contains(it) },
                  currentCount = current,
                  // Merge only makes sense within the same list-based mode; Global has no list.
                  canMerge =
                      backup.splitMode == mode.value && backup.splitMode != SplitTunnelMode.GLOBAL))
        }
        .onFailure {
          importError.set(
              (it as? SplitTunnelBackup.BackupParseException)?.error
                  ?: SplitTunnelBackup.ParseError.NOT_A_BACKUP)
        }
  }

  /**
   * Applies the staged [pendingImport]. [replace] overwrites the current selection and switches to
   * the backup's mode; otherwise the backup is merged into the current selection (only offered when
   * the modes already match). Restarts the VPN and refreshes the displayed state.
   */
  fun applyImport(replace: Boolean) {
    val preview = pendingImport.value ?: return
    val backup = preview.backup
    val backupPkgs = backup.apps.map { it.pkg }.filter { it.isNotEmpty() }.distinct()
    // Preserve the list the backup doesn't touch (each mode has its own list).
    val currentIncluded = App.get().includedPackageNames()
    val currentExcluded = App.get().excludedPackageNames()
    if (replace) {
      when (backup.splitMode) {
        SplitTunnelMode.INCLUDE ->
            App.get().applyImportedSelection(SplitTunnelMode.INCLUDE, backupPkgs, currentExcluded)
        SplitTunnelMode.EXCLUDE ->
            App.get().applyImportedSelection(SplitTunnelMode.EXCLUDE, currentIncluded, backupPkgs)
        SplitTunnelMode.GLOBAL ->
            App.get()
                .applyImportedSelection(SplitTunnelMode.GLOBAL, currentIncluded, currentExcluded)
      }
    } else {
      // Merge into the current (matching, list-based) mode.
      when (mode.value) {
        SplitTunnelMode.INCLUDE ->
            App.get()
                .applyImportedSelection(
                    SplitTunnelMode.INCLUDE,
                    (currentIncluded + backupPkgs).distinct(),
                    currentExcluded)
        SplitTunnelMode.EXCLUDE ->
            App.get()
                .applyImportedSelection(
                    SplitTunnelMode.EXCLUDE,
                    currentIncluded,
                    (currentExcluded + backupPkgs).distinct())
        SplitTunnelMode.GLOBAL -> {}
      }
    }
    pendingImport.set(null)
    initSelectedPackageNames()
  }

  fun dismissImport() {
    pendingImport.set(null)
  }

  fun dismissImportError() {
    importError.set(null)
  }
}

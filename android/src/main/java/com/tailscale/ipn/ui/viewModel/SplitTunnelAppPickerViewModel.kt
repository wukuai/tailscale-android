// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.viewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tailscale.ipn.App
import com.tailscale.ipn.mdm.MDMSettings
import com.tailscale.ipn.mdm.SettingState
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
  val selectedPackageNames: StateFlow<List<String>> = MutableStateFlow(listOf())

  val allowSelected: StateFlow<Boolean> = MutableStateFlow(App.get().allowSelectedPackages())
  val showHeaderMenu: StateFlow<Boolean> = MutableStateFlow(false)
  val showSwitchDialog: StateFlow<Boolean> = MutableStateFlow(false)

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
    allowSelected.set(App.get().allowSelectedPackages())
    selectedPackageNames.set(
        App.get()
            .selectedPackageNames()
            .let {
              if (!allowSelected.value) {
                it.union(App.get().builtInDisallowedPackageNames)
              } else {
                it
              }
            }
            .intersect(installedApps.value.map { it.packageName }.toSet())
            .toList())
  }

  fun performSelectionSwitch() {
    App.get().switchUserSelectedPackages()
    // Preserve the search term and system-app visibility across the mode switch so the user's
    // context is not reset; only the selection itself is cleared (the two modes share one set).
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
          App.get().updateUserSelectedPackages(selectedPackageNames.value)
        }
  }
}

// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.model

/**
 * How the VPN decides which apps' traffic goes through Tailscale.
 *
 * - [GLOBAL]: every app uses Tailscale (the default), no per-app selection.
 * - [INCLUDE]: only the apps in the include list use Tailscale.
 * - [EXCLUDE]: the apps in the exclude list bypass Tailscale; everything else uses it.
 *
 * The include and exclude lists are stored separately so switching modes preserves each one.
 */
enum class SplitTunnelMode(val storageValue: String) {
  GLOBAL("global"),
  INCLUDE("include"),
  EXCLUDE("exclude");

  companion object {
    fun fromStorage(value: String?): SplitTunnelMode =
        entries.find { it.storageValue == value } ?: GLOBAL
  }
}

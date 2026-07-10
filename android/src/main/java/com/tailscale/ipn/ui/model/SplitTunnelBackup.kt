// Copyright (c) Tailscale Inc & AUTHORS
// SPDX-License-Identifier: BSD-3-Clause

package com.tailscale.ipn.ui.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The on-disk format for exporting/importing the split-tunneling app selection so it can be
 * restored on a new device or after resetting the app.
 *
 * [version] is the format version, not the app or Tailscale version. It lets an older app refuse a
 * backup written by a newer, incompatible format instead of importing it incorrectly. Bump it only
 * when the shape of this file changes in a backwards-incompatible way.
 */
@Serializable
data class SplitTunnelBackup(
    val type: String = TYPE,
    val version: Int = VERSION,
    // "global", "include", or "exclude". For global, [apps] is empty.
    val mode: String,
    val apps: List<BackupApp>,
) {
  @Serializable
  data class BackupApp(
      val pkg: String,
      // Human-readable app name at export time, purely for readability of the file and for showing
      // which apps are missing on import. The package name is the authoritative identifier.
      @SerialName("label") val label: String = "",
  )

  val splitMode: SplitTunnelMode
    get() = SplitTunnelMode.fromStorage(mode)

  companion object {
    const val TYPE = "tailscale-split-tunnel"
    // Bumped to 2 when Global became a mode. Version-1 backups (include/exclude only) still import.
    const val VERSION = 2

    private val json = Json {
      prettyPrint = true
      ignoreUnknownKeys = true
      encodeDefaults = true
    }

    fun encode(mode: SplitTunnelMode, packages: List<Pair<String, String>>): String {
      val backup =
          SplitTunnelBackup(
              mode = mode.storageValue,
              apps = packages.map { BackupApp(pkg = it.first, label = it.second) })
      return json.encodeToString(backup)
    }

    /**
     * Parses and validates [text] as a split-tunnel backup. Returns a failure with a caller-facing
     * reason ([ParseError]) rather than throwing, so the UI can show a clear message.
     */
    fun decode(text: String): Result<SplitTunnelBackup> {
      val parsed =
          try {
            json.decodeFromString<SplitTunnelBackup>(text)
          } catch (e: Exception) {
            return Result.failure(BackupParseException(ParseError.NOT_A_BACKUP))
          }
      if (parsed.type != TYPE) {
        return Result.failure(BackupParseException(ParseError.NOT_A_BACKUP))
      }
      if (parsed.version > VERSION) {
        return Result.failure(BackupParseException(ParseError.NEWER_VERSION))
      }
      val validMode =
          SplitTunnelMode.entries.any { it.storageValue == parsed.mode }
      if (!validMode) {
        return Result.failure(BackupParseException(ParseError.NOT_A_BACKUP))
      }
      return Result.success(parsed)
    }
  }

  /** Reasons a backup could not be imported, mapped to user-facing strings by the caller. */
  enum class ParseError {
    // The content is not a Tailscale split-tunnel backup (wrong/garbled JSON or wrong type).
    NOT_A_BACKUP,
    // The backup was written by a newer, unsupported format version.
    NEWER_VERSION,
  }

  /** Carries a [ParseError] through [Result.failure] so [decode] can report why without throwing. */
  class BackupParseException(val error: ParseError) : Exception()
}

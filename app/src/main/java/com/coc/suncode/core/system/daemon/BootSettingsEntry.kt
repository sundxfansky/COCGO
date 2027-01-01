package com.coc.suncode.core.system.daemon

// This non-exported manifest alias is the only path from the boot service to the launcher.
internal const val BOOT_SETTINGS_ENTRY = "com.coc.suncode.BootSettingsEntry"

internal fun isFreshBootEntry(component: String?, restored: Boolean, fromHistory: Boolean): Boolean =
    component == BOOT_SETTINGS_ENTRY && !restored && !fromHistory

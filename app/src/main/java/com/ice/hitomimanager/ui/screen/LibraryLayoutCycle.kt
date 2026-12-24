package com.ice.hitomimanager.ui.screen

import com.ice.hitomimanager.data.model.LibraryLayoutMode

internal fun LibraryLayoutMode.nextMode(allowDirectory: Boolean): LibraryLayoutMode = when (this) {
    LibraryLayoutMode.List -> LibraryLayoutMode.Grid
    LibraryLayoutMode.Grid -> if (allowDirectory) LibraryLayoutMode.Directory else LibraryLayoutMode.List
    LibraryLayoutMode.Directory -> if (allowDirectory) LibraryLayoutMode.List else LibraryLayoutMode.Grid
}

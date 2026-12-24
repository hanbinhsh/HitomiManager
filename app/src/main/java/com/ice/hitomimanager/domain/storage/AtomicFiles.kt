package com.ice.hitomimanager.domain.storage

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// Staged files must be on the same filesystem as the destination.
internal fun File.replaceAtomically(target: File) {
    Files.move(toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

package com.vpr.screenlate.core.anki.audio

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Publishes a complete cached file while previous readers keep their open file. */
internal fun publishAudioCacheFile(file: File, write: (File) -> Unit) {
    val staged = File.createTempFile("audio-", ".tmp", file.parentFile)
    try {
        write(staged)
        Files.move(staged.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        staged.delete()
    }
}

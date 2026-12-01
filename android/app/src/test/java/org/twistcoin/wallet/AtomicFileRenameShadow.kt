package org.twistcoin.wallet

import android.util.AtomicFile
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Implementation
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Host-only adaptation: Android rename replaces existing files; Windows File.renameTo does not. */
@Implements(value=AtomicFile::class,minSdk=30)
class AtomicFileRenameShadow {
    companion object {
        @JvmStatic @Implementation
        fun rename(source: File, target: File) {
            Files.move(source.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
        }
    }
}

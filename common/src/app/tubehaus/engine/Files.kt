package app.tubehaus.engine

import okio.FileSystem
import okio.Path


fun Path.readTextOrNull(): String? = if (FileSystem.SYSTEM.exists(this)) FileSystem.SYSTEM.read(this) { readUtf8() } else null

fun Path.writeText(text: String) {
    parent?.let { FileSystem.SYSTEM.createDirectories(it) }
    FileSystem.SYSTEM.write(this) { writeUtf8(text) }
}

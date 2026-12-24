package dev.nanovoice

import dev.nanovoice.agent.AgentDocument
import java.io.File
import java.util.UUID

/** A file of the agent kept for the chat: [path] is relative to the folder of [ReceivedFiles], "<id>/<name>". */
data class ReceivedFile(val path: String, val name: String, val size: Long, val mime: String)

/**
 * The files the agent sent that are not pictures (a PDF, a table), kept in the app's private files while a message of
 * the chat shows them: from there "Apri" hands them to another app and "Salva" copies them where the person chooses.
 * Each one in a folder of its own, so two files with the same name never replace each other.
 */
class ReceivedFiles(private val dir: File, private val now: () -> Long = System::currentTimeMillis) {
    /** Keeps [document] under [name]; null for a file the phone should not open from a chat (an app to install). */
    fun keep(name: String, document: AgentDocument): ReceivedFile? {
        val clean = safeName(name)
        if (installable(clean, document.mime)) return null
        val id = UUID.randomUUID().toString()
        val folder = File(dir, id)
        if (!folder.mkdirs()) return null
        val file = File(folder, clean)
        return runCatching {
            file.writeBytes(document.bytes)
            ReceivedFile("$id/$clean", clean, document.bytes.size.toLong(), document.mime)
        }.getOrElse {
            folder.deleteRecursively() // no space: the chat says the file came, without it
            null
        }
    }

    /** The file on disk, or null when it is gone or [file] points outside the folder. */
    fun fileOf(file: ReceivedFile): File? = resolve(dir, file)

    /**
     * Deletes the files no message refers to any more ("Cancella i messaggi", or messages too old to keep). One kept in
     * the last minutes is left alone: its message may not be in the conversation being saved yet.
     */
    fun keepOnly(paths: Set<String>) {
        val wanted = paths.map { it.substringBefore('/') }.toSet()
        dir.listFiles().orEmpty().forEach { folder ->
            if (folder.name !in wanted && now() - folder.lastModified() > GRACE_MS) folder.deleteRecursively()
        }
    }

    companion object {
        private const val GRACE_MS = 10 * 60_000L

        /** Where the chat keeps them, inside the app's files (shared with "Apri" through the FileProvider). */
        fun folderIn(filesDir: File) = File(filesDir, "chat/received")

        fun resolve(dir: File, file: ReceivedFile): File? {
            val target = File(dir, file.path).canonicalFile
            val root = dir.canonicalFile
            return target.takeIf { it.path.startsWith(root.path + File.separator) && it.isFile }
        }

        /** The name without folders or characters a file system refuses, never empty or hidden. */
        internal fun safeName(name: String): String {
            val base = name.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[\\u0000-\\u001f\\u007f:*?\"<>|]"), "_").trim().trimStart('.')
            return base.take(120).ifEmpty { "file" }
        }

        /** An app to install, sent through a chat: never offered to open (the agent reads text written by others). */
        internal fun installable(name: String, mime: String) =
            name.lowercase().let { it.endsWith(".apk") || it.endsWith(".apks") || it.endsWith(".xapk") } ||
                mime == "application/vnd.android.package-archive"
    }
}

/** "1,2 MB", "340 kB", "12 byte": the size shown on the file in the chat. */
fun humanSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(java.util.Locale.ITALIAN, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> "${bytes / 1024} kB"
    else -> "$bytes byte"
}

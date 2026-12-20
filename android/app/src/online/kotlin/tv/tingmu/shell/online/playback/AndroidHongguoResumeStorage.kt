package tv.tingmu.shell.online.playback

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** App-private, non-backed-up storage. Build this once with one repository and don't
 * expose its path to provider code, login DOM, intents, media keys, or diagnostics. */
internal class AndroidHongguoResumeStorage(context: Context) : HongguoResumeStorage {
    private val path = File(context.applicationContext.noBackupFilesDir, "tingmu_hongguo_resume.v1")
    private val file = AtomicFile(path)

    override fun read(): String? {
        val stream = try { file.openRead() } catch (e: FileNotFoundException) {
            if (!path.exists() && !File("$path.bak").exists() && !File("$path.new").exists()) return null
            throw e
        }
        return stream.use {
            val data = ByteArray(HongguoDurableResume.MAX_TEXT_SIZE + 1)
            var length = 0
            while (length < data.size) {
                val count = it.read(data, length, data.size - length)
                if (count == -1) break
                length += count
            }
            if (length == data.size) throw IOException("Bookmark snapshot too large")
            String(data, 0, length, Charsets.US_ASCII)
        }
    }

    override fun replace(encoded: String?) {
        if (encoded == null) {
            file.delete()
        } else {
            val data = encoded.toByteArray(Charsets.US_ASCII)
            if (data.size > HongguoDurableResume.MAX_TEXT_SIZE) throw IOException("Bookmark snapshot too large")
            val stream = file.startWrite()
            try {
                stream.write(data)
                stream.fd.sync()
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        }
        // Some Android AtomicFile versions report rename/delete failures only in system logs.
        if (read() != encoded) throw IOException("Bookmark transaction not verified")
    }
}

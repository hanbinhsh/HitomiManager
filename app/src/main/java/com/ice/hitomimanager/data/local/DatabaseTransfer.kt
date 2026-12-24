package com.ice.hitomimanager.data.local

import com.ice.hitomimanager.domain.storage.replaceAtomically
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.ice.hitomimanager.data.model.AWAITING_RESCAN
import com.ice.hitomimanager.data.model.DatabaseImportResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

internal class DatabaseTransfer(
    private val context: Context,
    name: String = AppDatabase.DATABASE_NAME
) {
    private val live = context.getDatabasePath(name)

    fun exportTo(uri: Uri, current: AppDatabase) {
        checkpoint(current)
        check(live.isFile && live.length() > 0) { "数据库文件不存在" }
        context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
            live.inputStream().use { it.copyTo(output) }
        } ?: error("无法打开导出文件")
    }

    suspend fun importFrom(
        uri: Uri,
        current: AppDatabase,
        close: () -> Unit,
        reopen: () -> AppDatabase
    ): DatabaseImportResult {
        val staged = File.createTempFile("import-", ".db", live.parentFile)
        try {
            context.contentResolver.openInputStream(uri)?.use { it.copyAndSync(staged) }
                ?: error("无法打开导入文件")
            val info = validate(staged)
            val candidate = AppDatabase.openNamed(context, staged.name)
            try {
                // Let Room migrate and validate the copy before touching the running library.
                candidate.bookDao().markAllSourcesAwaitingRescan(AWAITING_RESCAN, System.currentTimeMillis())
                checkpoint(candidate)
            } finally {
                candidate.close()
            }
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                checkpoint(current)
                replace(staged, close, reopen)
            }
            return info
        } finally {
            context.deleteDatabase(staged.name)
        }
    }

    private fun validate(file: File): DatabaseImportResult {
        val bytes = file.length()
        require(bytes > 0) { "导入文件为空" }
        return SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { database ->
            database.rawQuery("PRAGMA integrity_check", null).use {
                require(it.moveToFirst() && it.getString(0) == "ok") { "数据库完整性检查失败" }
            }
            database.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='book'", null).use {
                require(it.moveToFirst()) { "所选文件不是 HitomiManager 数据库" }
            }
            val version = database.version
            require(version in 3..AppDatabase.VERSION) { "不支持的数据库版本：$version" }
            // A copied identity hash alone is not proof that every table is intact.
            database.execSQL("DROP TABLE IF EXISTS room_master_table")
            DatabaseImportResult(importedBytes = bytes, databaseVersion = version)
        }
    }

    private fun replace(staged: File, close: () -> Unit, reopen: () -> AppDatabase) {
        val backup = File.createTempFile("rollback-", ".db", live.parentFile)
        var needsRollback = false
        try {
            close()
            live.inputStream().use { it.copyAndSync(backup) }
            check(backup.length() == live.length()) { "无法备份原数据库" }
            removeSidecars()
            staged.replaceAtomically(live)
            needsRollback = true
            reopen().openHelper.writableDatabase
            needsRollback = false
        } catch (failure: Exception) {
            try {
                if (needsRollback) {
                    close()
                    removeSidecars()
                    backup.replaceAtomically(live)
                    needsRollback = false
                }
                reopen().openHelper.writableDatabase
            } catch (restoreFailure: Exception) {
                failure.addSuppressed(restoreFailure)
            }
            throw failure
        } finally {
            // If the filesystem itself rejected rollback, retain the last valid backup.
            if (!needsRollback) backup.delete()
        }
    }

    private fun checkpoint(database: AppDatabase) {
        database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use {
            check(it.moveToFirst() && it.getInt(0) == 0) { "数据库正在使用中，请稍后重试" }
        }
    }

    private fun removeSidecars() {
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            val sidecar = File(live.path + suffix)
            check(!sidecar.exists() || sidecar.delete()) { "无法关闭原数据库的临时文件" }
        }
    }

    private fun InputStream.copyAndSync(destination: File) {
        destination.outputStream().use { output ->
            copyTo(output)
            output.fd.sync()
        }
    }
}

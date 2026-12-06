package io.mo.xatype.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import io.mo.xatype.dict.MigrationMailbox
import io.mo.xatype.dict.OnlineDictStore
import java.io.FileNotFoundException

/** Hands the queued word list to the input method process, which cannot read module storage directly. */
class OnlineDictContentProvider : ContentProvider() {
    override fun onCreate() = true

    private fun checkCaller() = ProviderAccess.require(context, ProviderAccess.IME_ONLY)

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        checkCaller()
        val ctx = checkNotNull(context)
        return when (method) {
            "state" -> OnlineDictStore.snapshot(ctx)
            "report" -> { OnlineDictStore.report(ctx, extras); Bundle() }
            "migration-pending" -> Bundle().apply { putBoolean("pending", MigrationMailbox.hasPending()) }
            "migration-claim" -> MigrationMailbox.claim(extras?.getInt("moduleVersion") ?: 0)
            "migration-active" -> Bundle().apply { putBoolean("active", MigrationMailbox.active(arg)) }
            "migration-progress" -> { MigrationMailbox.updateProgress(arg, extras); Bundle() }
            "migration-result" -> { MigrationMailbox.complete(arg, extras); Bundle() }
            else -> super.call(method, arg, extras)
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        checkCaller()
        if (uri.buildUpon().clearQuery().build() != WORDS_URI || mode != "r") {
            throw FileNotFoundException("Read-only word list URI required")
        }
        val revision = uri.getQueryParameter(OnlineDictStore.REVISION)?.let {
            it.toLongOrNull() ?: throw FileNotFoundException("Invalid word list revision")
        }
        return OnlineDictStore.openWords(checkNotNull(context), revision)
    }

    override fun getType(uri: Uri) = "text/plain"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        val CONTENT_URI: Uri = Uri.parse("content://io.mo.xatype.dictprovider")
        val WORDS_URI: Uri = Uri.parse("content://io.mo.xatype.dictprovider/words")
        val MIGRATION_URI: Uri = Uri.parse("content://io.mo.xatype.dictprovider/migration")
    }
}

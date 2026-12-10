package fr.spectre

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores a single encrypted credential in an app-private, non-backed-up database. */
internal class WindyKeyStore(context: Context) {
    private val appContext = context.applicationContext

    suspend fun read(): String = withContext(Dispatchers.IO) {
        synchronized(lock) {
            Database(appContext).use { database ->
                database.readableDatabase.query(
                    TABLE, arrayOf("ciphertext", "iv"), "id = 1", null, null, null, null
                ).use { cursor ->
                    if (!cursor.moveToFirst()) "" else {
                        val cipher = Cipher.getInstance(TRANSFORMATION)
                        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, cursor.getBlob(1)))
                        cipher.doFinal(cursor.getBlob(0)).decodeToString()
                    }
                }
            }
        }
    }

    suspend fun save(value: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            Database(appContext).use { database ->
                val db = database.writableDatabase
                if (value.isEmpty()) {
                    db.delete(TABLE, "id = 1", null)
                } else {
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.ENCRYPT_MODE, secretKey())
                    val record = ContentValues().apply {
                        put("id", 1)
                        put("ciphertext", cipher.doFinal(value.encodeToByteArray()))
                        put("iv", cipher.iv)
                    }
                    check(db.insertWithOnConflict(TABLE, null, record, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
                }
            }
        }
        Unit
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return store.getKey(KEY_ALIAS, null) as? SecretKey
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
                init(KeyGenParameterSpec.Builder(
                    KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
                generateKey()
            }
    }

    private class Database(context: Context) : SQLiteOpenHelper(
        context, context.noBackupFilesDir.resolve("webcam-settings.db").absolutePath, null, 1
    ) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE $TABLE (id INTEGER PRIMARY KEY CHECK(id = 1), ciphertext BLOB NOT NULL, iv BLOB NOT NULL)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private companion object {
        val lock = Any()
        const val TABLE = "windy_key"
        const val KEY_ALIAS = "fr.spectre.windy.webcams"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

package com.savakid.installer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Menerima callback dari Android PackageInstaller.Session.
 * Pemasangan lewat sesi PackageInstaller ini membebaskan SavaKid Jr dari
 * Pengaturan Terbatas (Restricted Settings) pada Android 13, 14, dan 15.
 */
class InstallerResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SESSION_CALLBACK) return

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirmIntent) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                sendUiBroadcast(context, success = true, message = "SavaKid Jr berhasil dipasang")
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                sendUiBroadcast(context, success = false, message = "Pemasangan dibatalkan pengguna")
            }
            else -> {
                val detail = message.ifBlank { "Pemasangan gagal (kode $status)" }
                sendUiBroadcast(context, success = false, message = detail)
            }
        }
    }

    private fun sendUiBroadcast(context: Context, success: Boolean, message: String) {
        val update = Intent(ACTION_INSTALL_RESULT).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_SUCCESS, success)
            putExtra(EXTRA_MESSAGE, message)
        }
        context.sendBroadcast(update)
    }

    companion object {
        const val ACTION_SESSION_CALLBACK = "com.savakid.installer.ACTION_SESSION_CALLBACK"
        const val ACTION_INSTALL_RESULT = "com.savakid.installer.ACTION_INSTALL_RESULT"
        const val EXTRA_SUCCESS = "extra_success"
        const val EXTRA_MESSAGE = "extra_message"
    }
}

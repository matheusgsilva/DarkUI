package com.matheus.darkui.pack

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.io.File

/**
 * Installs the generated pack through a PackageInstaller session. Unlike opening
 * the APK file, a session tells why Android refused a package.
 */
class PackInstaller(private val context: Context) {
    companion object {
        const val GENERATED_PACK = "com.matheus.darkui.generatedpack"
        private const val ACTION_RESULT = "com.matheus.darkui.INSTALL_RESULT"

        fun describe(status: Int, detail: String?): String {
            val reason = when (status) {
                PackageInstaller.STATUS_SUCCESS -> return "Pack instalado! Agora abra o Theme Park e aplique."
                PackageInstaller.STATUS_FAILURE_ABORTED ->
                    "Instalação cancelada ou bloqueada pelo Android."
                PackageInstaller.STATUS_FAILURE_BLOCKED ->
                    "O celular bloqueou a instalação. Veja o Bloqueador automático e o Play Protect."
                PackageInstaller.STATUS_FAILURE_CONFLICT ->
                    "Há um DarkUI Generated antigo com outra assinatura. Desinstale-o e tente de novo."
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "O pack não é compatível com este celular."
                PackageInstaller.STATUS_FAILURE_INVALID -> "O Android considerou o pack inválido."
                PackageInstaller.STATUS_FAILURE_STORAGE -> "Falta espaço no celular para instalar."
                else -> "O Android não instalou o pack."
            }
            return if (detail.isNullOrBlank()) reason else "$reason\n($detail)"
        }
    }

    private var receiver: BroadcastReceiver? = null

    @Volatile
    private var currentSession = -1

    fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun permissionIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** [onResult] gets the final answer, after the user confirmed or refused. */
    fun listen(onResult: (status: Int, detail: String?) -> Unit) {
        close()
        val listener = object : BroadcastReceiver() {
            override fun onReceive(ignored: Context, intent: Intent) {
                // An abandoned older session answers too; only the current one matters.
                if (intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != currentSession) return
                val status = intent.getIntExtra(
                    PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE
                )
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    onResult(status, detail)
                    return
                }
                val question = IntentCompat.getParcelableExtra(
                    intent, Intent.EXTRA_INTENT, Intent::class.java
                )
                runCatching {
                    context.startActivity(
                        requireNotNull(question) { "Sem tela de confirmação" }
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.onFailure { onResult(PackageInstaller.STATUS_FAILURE, it.message) }
            }
        }
        ContextCompat.registerReceiver(
            context, listener, IntentFilter(ACTION_RESULT), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiver = listener
    }

    /** Hands the APK to Android, which then asks the user to confirm. */
    fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        currentSession = -1
        // A confirmation that was dismissed leaves its session behind.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }

        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(GENERATED_PACK)
        params.setSize(apk.length())
        // Updates of a pack that DarkUI installed go through without a question,
        // when Android allows it; otherwise it asks as usual.
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        currentSession = id

        installer.openSession(id).use { session ->
            session.openWrite("pack.apk", 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            // Android fills in the result, so the intent has to be mutable.
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val answer = PendingIntent.getBroadcast(
                context,
                id,
                Intent(ACTION_RESULT).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or mutable
            )
            session.commit(answer.intentSender)
        }
    }

    fun close() {
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
    }

    fun isGeneratedPackInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo(GENERATED_PACK, 0)
        true
    }.getOrDefault(false)
}

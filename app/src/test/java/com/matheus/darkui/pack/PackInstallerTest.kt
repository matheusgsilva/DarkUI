package com.matheus.darkui.pack

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PackInstallerTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun answer(status: Int, detail: String? = null, question: Intent? = null) {
        context.sendBroadcast(
            Intent("com.matheus.darkui.INSTALL_RESULT").setPackage(context.packageName)
                .putExtra(PackageInstaller.EXTRA_STATUS, status)
                .putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, detail)
                .putExtra(Intent.EXTRA_INTENT, question)
        )
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun confirmationScreenOpensAndTheResultIsReported() {
        val results = mutableListOf<Pair<Int, String?>>()
        val installer = PackInstaller(context)
        installer.listen { status, detail -> results += status to detail }

        answer(PackageInstaller.STATUS_PENDING_USER_ACTION, question = Intent("test.CONFIRM"))
        assertTrue(results.isEmpty())
        assertEquals("test.CONFIRM", shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity.action)

        answer(PackageInstaller.STATUS_FAILURE_INVALID, "INSTALL_FAILED_TEST_ONLY")
        assertEquals(listOf(PackageInstaller.STATUS_FAILURE_INVALID to "INSTALL_FAILED_TEST_ONLY"), results.toList())
        installer.close()
    }

    @Test
    fun failureTextKeepsTheReasonFromAndroid() {
        val text = PackInstaller.describe(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_UPDATE_INCOMPATIBLE")
        assertTrue(text.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE"))
        assertFalse(PackInstaller.describe(PackageInstaller.STATUS_SUCCESS, null).contains("não"))
    }
}

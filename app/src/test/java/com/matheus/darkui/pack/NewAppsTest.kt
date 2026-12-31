package com.matheus.darkui.pack

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.matheus.darkui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NewAppsTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun packagesAreReadFromTheAppFilterOfThePack() {
        val filter = """<item component="ComponentInfo{com.a/com.a.Main}" drawable="icon_0000" />
            <item component="ComponentInfo{com.a/com.a.Other}" drawable="icon_0000" />
            <item component="ComponentInfo{com.b/com.c.Main}" drawable="icon_0001" />"""
        assertEquals(setOf("com.a", "com.b"), NewApps.packagesIn(filter))
    }

    @Test
    fun withoutAPackThereIsNothingToAnnounce() = assertTrue(NewApps(context).missing().isEmpty())

    @Test
    fun notificationOpensTheUpdate() {
        NewApps(context).announce(listOf("Um", "Dois"))
        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        val shown = manager.allNotifications.single()
        assertEquals("2 apps novos sem ícone escuro", shown.extras.getString(Notification.EXTRA_TITLE))
        val opened = shadowOf(shown.contentIntent).savedIntent
        assertEquals(NewApps.ACTION_UPDATE, opened.action)
        assertEquals(MainActivity::class.java.name, opened.component?.className)
    }
}

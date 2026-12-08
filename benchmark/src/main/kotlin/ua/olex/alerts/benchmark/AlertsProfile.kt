package ua.olex.alerts.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val APP = "ua.olex.alerts"

/** The bottom navigation tab with this name: the lowest object carrying the text, since a page title can say the same word. */
private fun UiDevice.tab(name: String) {
    repeat(5) {
        waitForIdle()
        val node = findObjects(By.text(name)).maxByOrNull { it.visibleBounds.top }
        if (node != null) { try { node.click(); return } catch (_: StaleObjectException) { } }
    }
    error("No tab $name")
}

private fun UiDevice.onScreen(): String = findObjects(By.pkg(APP)).mapNotNull { it.text ?: it.contentDescription }.distinct().joinToString(" | ")

@RunWith(AndroidJUnit4::class)
class AlertsProfile {
    @get:Rule val profile = BaselineProfileRule()

    private fun MacrobenchmarkScope.nowShown() = check(device.wait(Until.hasObject(By.desc("Settings")), 15_000)) { "Now did not appear. On screen: ${device.onScreen()}" }

    @Test fun startup() {
        profile.collect(packageName = APP, includeInStartupProfile = true) {
            pressHome()
            startActivityAndWait()
            nowShown()
        }
    }

    @Test fun journeys() {
        profile.collect(packageName = APP, includeInStartupProfile = false) {
            pressHome()
            startActivityAndWait()
            nowShown()
            for (name in listOf("Classes", "Map", "Power")) {
                device.tab(name)
                device.waitForIdle()
                if (name == "Map") {
                    device.openAlertHistory()
                    device.pressBack()
                    check(device.wait(Until.hasObject(By.desc("Alert history")), 8_000))
                }
                device.pressBack()
                nowShown()
            }
            device.clickWhenSettings()
        }
    }
}

private fun UiDevice.clickWhenSettings() {
    // The page is still animating after the last tab, so the node can go stale between find and click: look it up again.
    repeat(5) {
        waitForIdle()
        val gear = wait(Until.findObject(By.desc("Settings")), 5_000) ?: return
        try { gear.click(); wait(Until.hasObject(By.text("Region")), 8_000); pressBack(); return } catch (_: StaleObjectException) { }
    }
}

private fun UiDevice.openAlertHistory() {
    repeat(3) {
        val action = wait(Until.findObject(By.desc("Alert history")), 5_000)
        if (action != null) {
            try {
                var target: androidx.test.uiautomator.UiObject2 = action
                while (!target.isClickable) target = target.parent ?: break
                target.click()
            } catch (_: StaleObjectException) { }
        }
        if (wait(Until.hasObject(By.text("Alert history")), 5_000)) return
    }
    val hierarchy = java.io.ByteArrayOutputStream()
    dumpWindowHierarchy(hierarchy)
    error("Alert history did not open. Foreground: $currentPackageName. Hierarchy: ${hierarchy.toString("UTF-8").take(12000)}")
}

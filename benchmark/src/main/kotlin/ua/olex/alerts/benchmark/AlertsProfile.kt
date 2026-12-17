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
                    check(device.wait(Until.hasObject(By.desc("More options")), 8_000)) { "Back did not return to Map" }
                    device.waitForIdle()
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
    // The history item and the destination have the same text. Require Back on
    // the destination so a still-open popup cannot be mistaken for the page.
    val history = By.text("Alert history")
    val more = By.desc("More options")
    val back = By.desc("Back")
    repeat(3) {
        waitForIdle()
        try {
            if (!hasObject(history)) {
                val menu = wait(Until.findObject(more), 5_000) ?: return@repeat
                menu.click()
            }
            if (!hasObject(back)) {
                val item = wait(Until.findObject(history), 5_000) ?: return@repeat
                waitForIdle()
                var target: androidx.test.uiautomator.UiObject2 = item
                while (!target.isClickable) target = target.parent ?: break
                target.click()
            }
            if (wait(Until.hasObject(back), 5_000)) {
                waitForIdle()
                if (hasObject(history) && !hasObject(more)) return
            }
        } catch (_: StaleObjectException) {
            // A data refresh may have replaced the item. Resolve fresh nodes.
        }
    }
    error("Alert history did not open. Foreground: $currentPackageName. On screen: ${onScreen()}")
}
